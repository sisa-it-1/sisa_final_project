package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.token.RefreshTokenFamilyMetadata;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenRotationStatus;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.VerifiedRefreshToken;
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
public class RefreshTokenV2Repository {

  private static final RedisScript<String> ISSUE_SCRIPT = script("issue-refresh-token-v2.lua");
  private static final RedisScript<String> FIND_SCRIPT = script("find-refresh-token-v2.lua");
  private static final RedisScript<String> ROTATE_SCRIPT = script("rotate-refresh-token-v2.lua");
  private static final RedisScript<String> REVOKE_SCRIPT = script("revoke-refresh-family-v2.lua");
  private static final int MAX_SNAPSHOT_LENGTH = 1024;

  private final StringRedisTemplate redisTemplate;

  public RefreshTokenInitialSaveStatus saveInitial(
      RefreshTokenFamilyMetadata family, RefreshTokenRecord token) {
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
                RefreshTokenV2Codec.tokenKey(family.currentTokenHash()),
                RefreshTokenV2Codec.familyKey(family.familyId())),
            RefreshTokenV2Codec.encodeToken(token),
            RefreshTokenV2Codec.encodeFamily(family),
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

  public Optional<VerifiedRefreshToken> findActive(String tokenHash, Instant now) {
    Objects.requireNonNull(now, "Current time must not be null.");
    String tokenKey = RefreshTokenV2Codec.tokenKey(tokenHash);

    // The preliminary read locates the family only. It never authorizes a request.
    String initialValue = redisTemplate.opsForValue().get(tokenKey);
    if (initialValue == null) {
      return Optional.empty();
    }
    RefreshTokenRecord initialToken = RefreshTokenV2Codec.decodeToken(initialValue);
    String familyKey = RefreshTokenV2Codec.familyKey(initialToken.familyId());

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

    RefreshTokenRecord token = RefreshTokenV2Codec.decodeToken(fields[1]);
    RefreshTokenFamilyMetadata family = RefreshTokenV2Codec.decodeFamily(fields[2]);
    long tokenExpiration = RefreshTokenV2Codec.decodeExpiration(fields[3]);
    long familyExpiration = RefreshTokenV2Codec.decodeExpiration(fields[4]);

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
        new VerifiedRefreshToken(
            family.userId(), family.familyId(), token.issuedAt(), token.expiresAt()));
  }

  public RefreshTokenRotationResult rotate(String oldHash, String newHash, Instant now) {
    String oldKey = RefreshTokenV2Codec.tokenKey(oldHash);
    String newKey = RefreshTokenV2Codec.tokenKey(newHash);
    long nowMillis = operationTime(now);
    String initial = redisTemplate.opsForValue().get(oldKey);
    if (initial == null) {
      return rotationFailure(RefreshTokenRotationStatus.INVALID);
    }
    RefreshTokenRecord located = RefreshTokenV2Codec.decodeToken(initial);
    String familyKey = RefreshTokenV2Codec.familyKey(located.familyId());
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
    RefreshTokenRecord token = RefreshTokenV2Codec.decodeToken(fields[1]);
    RefreshTokenFamilyMetadata family = RefreshTokenV2Codec.decodeFamily(fields[2]);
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
    return new RefreshTokenRotationResult(
        RefreshTokenRotationStatus.ROTATED,
        Optional.of(
            new VerifiedRefreshToken(
                family.userId(), family.familyId(), token.issuedAt(), token.expiresAt())));
  }

  public boolean revokeFamily(String tokenHash, Instant now) {
    String tokenKey = RefreshTokenV2Codec.tokenKey(tokenHash);
    long nowMillis = operationTime(now);
    String initial = redisTemplate.opsForValue().get(tokenKey);
    if (initial == null) {
      return false;
    }
    RefreshTokenRecord located = RefreshTokenV2Codec.decodeToken(initial);
    String result =
        redisTemplate.execute(
            REVOKE_SCRIPT,
            List.of(tokenKey, RefreshTokenV2Codec.familyKey(located.familyId())),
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

  private static RefreshTokenRotationResult rotationFailure(RefreshTokenRotationStatus status) {
    return new RefreshTokenRotationResult(status, Optional.empty());
  }

  private static IllegalStateException invalidSnapshot() {
    return new IllegalStateException("Invalid refresh token v2 operation result.");
  }

  private static RedisScript<String> script(String fileName) {
    DefaultRedisScript<String> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/" + fileName));
    script.setResultType(String.class);
    return script;
  }
}
