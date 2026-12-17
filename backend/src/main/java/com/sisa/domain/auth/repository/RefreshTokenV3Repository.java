package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenRotationStatus;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class RefreshTokenV3Repository {

  private static final RedisScript<String> ISSUE_SCRIPT = script("issue-refresh-token-v3.lua");
  private static final RedisScript<String> FIND_SCRIPT = script("find-refresh-token-v3.lua");
  private static final RedisScript<String> ROTATE_SCRIPT = script("rotate-refresh-token-v3.lua");
  private static final RedisScript<String> REVOKE_SCRIPT = script("revoke-refresh-family-v3.lua");
  private static final RedisScript<String> CHANGE_CONTEXT_SCRIPT =
      script("change-tenant-context-v3.lua");
  private static final int MAX_SNAPSHOT_LENGTH = 1024;

  private final StringRedisTemplate redisTemplate;

  public RefreshTokenInitialSaveStatus saveInitial(
      RefreshTokenV3FamilyMetadata family, RefreshTokenRecord token) {
    Objects.requireNonNull(family, "Token family must not be null.");
    Objects.requireNonNull(token, "Refresh token record must not be null.");

    if (family.status() != RefreshTokenFamilyStatus.ACTIVE
        || token.state() != RefreshTokenState.ACTIVE
        || !family.familyId().equals(token.familyId())
        || !family.createdAt().equals(token.issuedAt())
        || !family.expiresAt().equals(token.expiresAt())) {
      throw new IllegalArgumentException("Invalid initial refresh token state.");
    }

    String result =
        redisTemplate.execute(
            ISSUE_SCRIPT,
            List.of(
                RefreshTokenV3Codec.tokenKey(family.currentTokenHash()),
                RefreshTokenV3Codec.familyKey(family.familyId())),
            RefreshTokenV3Codec.encodeToken(token),
            RefreshTokenV3Codec.encodeFamily(family),
            Long.toString(family.expiresAt().toEpochMilli()));

    if (result == null) {
      throw invalidSnapshot();
    }
    return switch (result) {
      case "SAVED" -> RefreshTokenInitialSaveStatus.SAVED;
      case "TOKEN_COLLISION" -> RefreshTokenInitialSaveStatus.TOKEN_COLLISION;
      case "FAMILY_COLLISION" -> RefreshTokenInitialSaveStatus.FAMILY_COLLISION;
      case "EXPIRED" -> RefreshTokenInitialSaveStatus.EXPIRED;
      default -> throw invalidSnapshot();
    };
  }

  public Optional<VerifiedRefreshTokenV3> findActive(String tokenHash, Instant now) {
    Objects.requireNonNull(now, "Current time must not be null.");
    String tokenKey = RefreshTokenV3Codec.tokenKey(tokenHash);

    // The preliminary read locates the family only. It never authorizes a request.
    String initialValue = redisTemplate.opsForValue().get(tokenKey);
    if (initialValue == null) {
      return Optional.empty();
    }
    RefreshTokenRecord initialToken = RefreshTokenV3Codec.decodeToken(initialValue);
    String familyKey = RefreshTokenV3Codec.familyKey(initialToken.familyId());

    // Both records and their expiration times are read in one Redis script.
    String result = redisTemplate.execute(FIND_SCRIPT, List.of(tokenKey, familyKey));
    if ("MISSING".equals(result)) {
      return Optional.empty();
    }
    if (result == null || result.length() > MAX_SNAPSHOT_LENGTH) {
      throw invalidSnapshot();
    }
    String[] fields = result.split("\n", -1);
    if (fields.length != 5 || !"FOUND".equals(fields[0])) {
      throw invalidSnapshot();
    }

    RefreshTokenRecord token = RefreshTokenV3Codec.decodeToken(fields[1]);
    RefreshTokenV3FamilyMetadata family = RefreshTokenV3Codec.decodeFamily(fields[2]);
    long tokenExpiration = RefreshTokenV3Codec.decodeExpiration(fields[3]);
    long familyExpiration = RefreshTokenV3Codec.decodeExpiration(fields[4]);

    if (!initialToken.familyId().equals(token.familyId())
        || !token.familyId().equals(family.familyId())
        || token.issuedAt().isBefore(family.createdAt())
        || !token.expiresAt().equals(family.expiresAt())
        || tokenExpiration != token.expiresAt().toEpochMilli()
        || familyExpiration != family.expiresAt().toEpochMilli()) {
      throw invalidSnapshot();
    }

    if (!family.isActiveAt(now) || !token.isWithinLifetime(now)) {
      return Optional.empty();
    }
    boolean current = family.currentTokenHash().equals(tokenHash);
    if (token.state() == RefreshTokenState.USED && !current) {
      return Optional.empty();
    }
    if (token.state() != RefreshTokenState.ACTIVE || !current) {
      throw invalidSnapshot();
    }

    return Optional.of(
        new VerifiedRefreshTokenV3(
            family.userId(),
            family.familyId(),
            token.issuedAt(),
            token.expiresAt(),
            family.tenantContext()));
  }

  public RefreshTokenV3RotationResult rotate(String oldHash, String newHash, Instant now) {
    String oldKey = RefreshTokenV3Codec.tokenKey(oldHash);
    String newKey = RefreshTokenV3Codec.tokenKey(newHash);
    long nowMillis = operationTime(now);
    String initial = redisTemplate.opsForValue().get(oldKey);
    if (initial == null) {
      return rotationFailure(RefreshTokenRotationStatus.INVALID);
    }
    RefreshTokenRecord located = RefreshTokenV3Codec.decodeToken(initial);
    String familyKey = RefreshTokenV3Codec.familyKey(located.familyId());
    String result =
        redisTemplate.execute(
            ROTATE_SCRIPT, List.of(oldKey, familyKey, newKey), Long.toString(nowMillis));
    if (result == null || result.length() > MAX_SNAPSHOT_LENGTH) {
      throw invalidSnapshot();
    }
    switch (result) {
      case "INVALID":
        return rotationFailure(RefreshTokenRotationStatus.INVALID);
      case "EXPIRED":
        return rotationFailure(RefreshTokenRotationStatus.EXPIRED);
      case "REVOKED":
        return rotationFailure(RefreshTokenRotationStatus.REVOKED);
      case "REUSE_DETECTED":
        return rotationFailure(RefreshTokenRotationStatus.REUSE_DETECTED);
      case "TOKEN_COLLISION":
        return rotationFailure(RefreshTokenRotationStatus.TOKEN_COLLISION);
      default:
        break;
    }
    String[] fields = result.split("\n", -1);
    if (fields.length != 3 || !"ROTATED".equals(fields[0])) {
      throw invalidSnapshot();
    }
    RefreshTokenRecord token = RefreshTokenV3Codec.decodeToken(fields[1]);
    RefreshTokenV3FamilyMetadata family = RefreshTokenV3Codec.decodeFamily(fields[2]);
    Instant normalizedNow = Instant.ofEpochMilli(nowMillis);
    if (!located.familyId().equals(token.familyId())
        || !token.familyId().equals(family.familyId())
        || token.state() != RefreshTokenState.ACTIVE
        || !family.isActiveAt(normalizedNow)
        || !family.currentTokenHash().equals(newHash)
        || oldHash.equals(newHash)
        || !token.issuedAt().equals(normalizedNow)
        || token.issuedAt().isBefore(located.issuedAt())
        || !token.expiresAt().equals(located.expiresAt())
        || !token.expiresAt().equals(family.expiresAt())) {
      throw invalidSnapshot();
    }
    return new RefreshTokenV3RotationResult(
        RefreshTokenRotationStatus.ROTATED,
        Optional.of(
            new VerifiedRefreshTokenV3(
                family.userId(),
                family.familyId(),
                token.issuedAt(),
                token.expiresAt(),
                family.tenantContext())));
  }

  public TenantContextChangeResult changeTenantContext(
      String oldHash,
      String newHash,
      Instant now,
      AuthenticatedSession session,
      TenantContext target) {
    Objects.requireNonNull(session, "Authenticated session must not be null.");
    Objects.requireNonNull(target, "Target tenant context must not be null.");
    String oldKey = RefreshTokenV3Codec.tokenKey(oldHash);
    String newKey = RefreshTokenV3Codec.tokenKey(newHash);
    long nowMillis = operationTime(now);
    TenantContext expected = session.tenantContext();

    // The verified JWT sid determines the family key, never the cookie contents.
    // No preliminary ACTIVE-token lookup: the Lua script must handle USED tokens.
    String result =
        redisTemplate.execute(
            CHANGE_CONTEXT_SCRIPT,
            List.of(oldKey, RefreshTokenV3Codec.familyKey(session.sessionId()), newKey),
            Long.toString(nowMillis),
            session.userId().toString(),
            expected.scope().name(),
            tenantValue(expected),
            target.scope().name(),
            tenantValue(target));
    if (result == null || result.length() > MAX_SNAPSHOT_LENGTH) {
      throw invalidSnapshot();
    }
    TenantContextChangeStatus failure =
        switch (result) {
          case "INVALID" -> TenantContextChangeStatus.INVALID;
          case "EXPIRED" -> TenantContextChangeStatus.EXPIRED;
          case "REVOKED" -> TenantContextChangeStatus.REVOKED;
          case "REUSE_DETECTED" -> TenantContextChangeStatus.REUSE_DETECTED;
          case "TOKEN_COLLISION" -> TenantContextChangeStatus.TOKEN_COLLISION;
          case "CONTEXT_CONFLICT" -> TenantContextChangeStatus.CONTEXT_CONFLICT;
          default -> null;
        };
    if (failure != null) {
      return new TenantContextChangeResult(failure, Optional.empty());
    }
    String[] fields = result.split("\\n", -1);
    if (fields.length != 3 || !"ROTATED".equals(fields[0])) {
      throw invalidSnapshot();
    }
    RefreshTokenRecord token = RefreshTokenV3Codec.decodeToken(fields[1]);
    RefreshTokenV3FamilyMetadata family = RefreshTokenV3Codec.decodeFamily(fields[2]);
    Instant normalizedNow = Instant.ofEpochMilli(nowMillis);
    // Validate the returned snapshot independently before exposing a successful result.
    if (!session.sessionId().equals(token.familyId())
        || !session.sessionId().equals(family.familyId())
        || family.userId() != session.userId()
        || token.state() != RefreshTokenState.ACTIVE
        || !family.isActiveAt(normalizedNow)
        || !family.currentTokenHash().equals(newHash)
        || oldHash.equals(newHash)
        || !token.issuedAt().equals(normalizedNow)
        || !token.expiresAt().equals(family.expiresAt())
        || !target.equals(family.tenantContext())) {
      throw invalidSnapshot();
    }
    return new TenantContextChangeResult(
        TenantContextChangeStatus.ROTATED,
        Optional.of(
            new VerifiedRefreshTokenV3(
                family.userId(),
                family.familyId(),
                token.issuedAt(),
                token.expiresAt(),
                family.tenantContext())));
  }

  private static String tenantValue(TenantContext context) {
    return context.tenantId() == null ? "-" : context.tenantId().toString();
  }

  public boolean revokeFamily(String tokenHash, Instant now) {
    String tokenKey = RefreshTokenV3Codec.tokenKey(tokenHash);
    long nowMillis = operationTime(now);
    String initial = redisTemplate.opsForValue().get(tokenKey);
    if (initial == null) {
      return false;
    }
    RefreshTokenRecord located = RefreshTokenV3Codec.decodeToken(initial);
    String result =
        redisTemplate.execute(
            REVOKE_SCRIPT,
            List.of(tokenKey, RefreshTokenV3Codec.familyKey(located.familyId())),
            Long.toString(nowMillis));
    if (result == null) {
      throw invalidSnapshot();
    }
    return switch (result) {
      case "REVOKED_NOW" -> true;
      case "INVALID", "EXPIRED", "REVOKED" -> false;
      default -> throw invalidSnapshot();
    };
  }

  private static long operationTime(Instant now) {
    Objects.requireNonNull(now, "Current time must not be null.");
    if (now.isBefore(Instant.EPOCH) || now.isAfter(Instant.ofEpochMilli(253402300799999L))) {
      throw new IllegalArgumentException("Current time is outside the supported range.");
    }
    return now.toEpochMilli();
  }

  private static RefreshTokenV3RotationResult rotationFailure(RefreshTokenRotationStatus status) {
    return new RefreshTokenV3RotationResult(status, Optional.empty());
  }

  private static IllegalStateException invalidSnapshot() {
    return new IllegalStateException("Invalid refresh token v3 operation result.");
  }

  private static RedisScript<String> script(String fileName) {
    DefaultRedisScript<String> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/" + fileName));
    script.setResultType(String.class);
    return script;
  }
}
