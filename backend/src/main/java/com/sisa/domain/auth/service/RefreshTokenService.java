package com.sisa.domain.auth.service;

import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.repository.RefreshTokenV3RotationResult;
import com.sisa.domain.auth.repository.TenantContextChangeResult;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.TenantContext;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class RefreshTokenService {

  private static final int MAXIMUM_ISSUE_ATTEMPTS = 3;

  private final RefreshTokenProperties properties;

  private final RefreshTokenGenerator generator;

  private final RefreshTokenHasher hasher;

  private final RefreshTokenV3Repository repository;

  private final Clock clock;

  public RefreshTokenService(
      RefreshTokenProperties properties,
      RefreshTokenGenerator generator,
      RefreshTokenHasher hasher,
      RefreshTokenV3Repository repository,
      @Qualifier("jwtClock") Clock clock) {

    this.properties = properties;
    this.generator = generator;
    this.hasher = hasher;
    this.repository = repository;
    this.clock = clock;
  }

  public IssuedRefreshToken issueRefreshToken(Long userId) {

    validateUserId(userId);

    try {

      UUID familyId = UUID.randomUUID();

      for (int attempt = 0; attempt < MAXIMUM_ISSUE_ATTEMPTS; attempt++) {

        String tokenValue = generator.generate();

        String tokenHash = hasher.hash(tokenValue);

        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);

        Instant expiresAt = issuedAt.plus(properties.ttl());

        RefreshTokenV3FamilyMetadata family =
            new RefreshTokenV3FamilyMetadata(
                userId,
                familyId,
                RefreshTokenFamilyStatus.ACTIVE,
                tokenHash,
                issuedAt,
                expiresAt,
                TenantContext.account());

        RefreshTokenRecord token =
            new RefreshTokenRecord(familyId, RefreshTokenState.ACTIVE, issuedAt, expiresAt);

        switch (repository.saveInitial(family, token)) {
          case SAVED -> {
            if (!isValidAt(issuedAt, expiresAt, clock.instant())) {

              throw new IllegalStateException("Refresh token expired during issuance.");
            }

            return new IssuedRefreshToken(tokenValue, familyId, issuedAt, expiresAt);
          }

          case TOKEN_COLLISION -> {
            // Retry only a confirmed collision.
          }

          case FAMILY_COLLISION -> familyId = UUID.randomUUID();

          case EXPIRED -> throw new IllegalStateException("Refresh token expired during issuance.");
        }
      }

      throw new IllegalStateException("Refresh token issuance attempts exhausted.");

    } catch (RuntimeException exception) {

      throw translateOperationFailure(exception);
    }
  }

  public VerifiedRefreshTokenV3 verifyRefreshToken(String tokenValue) {

    validateTokenFormat(tokenValue);

    Optional<VerifiedRefreshTokenV3> result;

    try {

      String tokenHash = hasher.hash(tokenValue);

      result =
          repository
              .findActive(tokenHash, clock.instant())
              .filter(token -> isValidAt(token.issuedAt(), token.expiresAt(), clock.instant()));

    } catch (RuntimeException exception) {

      throw translateOperationFailure(exception);
    }

    return result.orElseThrow(() -> new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID));
  }

  public RotatedRefreshToken rotateRefreshToken(String tokenValue) {

    validateTokenFormat(tokenValue);

    Optional<RotatedRefreshToken> result;

    try {

      result = rotateInternal(tokenValue);

    } catch (RuntimeException exception) {

      throw translateOperationFailure(exception);
    }

    return result.orElseThrow(() -> new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID));
  }

  private Optional<RotatedRefreshToken> rotateInternal(String tokenValue) {

    String oldHash = hasher.hash(tokenValue);

    for (int attempt = 0; attempt < MAXIMUM_ISSUE_ATTEMPTS; attempt++) {

      String nextValue = generator.generate();

      String nextHash = hasher.hash(nextValue);

      RefreshTokenV3RotationResult result = repository.rotate(oldHash, nextHash, clock.instant());

      switch (result.status()) {
        case ROTATED -> {
          VerifiedRefreshTokenV3 token = result.token().orElseThrow();

          if (!isValidAt(token.issuedAt(), token.expiresAt(), clock.instant())) {

            throw new IllegalStateException("Refresh token expired during rotation.");
          }

          IssuedRefreshToken issued =
              new IssuedRefreshToken(
                  nextValue, token.familyId(), token.issuedAt(), token.expiresAt());

          return Optional.of(
              new RotatedRefreshToken(token.userId(), issued, token.tenantContext()));
        }

        case TOKEN_COLLISION -> {
          // A confirmed collision has not changed the family.
        }

        case INVALID, EXPIRED, REVOKED, REUSE_DETECTED -> {
          return Optional.empty();
        }
      }
    }

    throw new IllegalStateException("Refresh token rotation attempts exhausted.");
  }

  public RotatedRefreshToken changeTenantContext(
      String tokenValue, AuthenticatedSession session, TenantContext target) {

    validateTokenFormat(tokenValue);
    Objects.requireNonNull(session, "Authenticated session must not be null.");
    Objects.requireNonNull(target, "Target tenant context must not be null.");

    AuthErrorCode rejection = AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED;
    try {
      String oldHash = hasher.hash(tokenValue);

      for (int attempt = 0; attempt < MAXIMUM_ISSUE_ATTEMPTS; attempt++) {
        String nextValue = generator.generate();
        String nextHash = hasher.hash(nextValue);

        // Do not pre-filter USED tokens with findActive: Lua owns reuse detection.
        TenantContextChangeResult result =
            repository.changeTenantContext(oldHash, nextHash, clock.instant(), session, target);

        switch (result.status()) {
          case ROTATED -> {
            VerifiedRefreshTokenV3 token = result.token().orElseThrow();
            if (token.userId() != session.userId()
                || !session.sessionId().equals(token.familyId())
                || !target.equals(token.tenantContext())
                || !isValidAt(token.issuedAt(), token.expiresAt(), clock.instant())) {
              throw new IllegalStateException("Invalid tenant context rotation result.");
            }
            IssuedRefreshToken issued =
                new IssuedRefreshToken(
                    nextValue, token.familyId(), token.issuedAt(), token.expiresAt());
            return new RotatedRefreshToken(token.userId(), issued, token.tenantContext());
          }
          case TOKEN_COLLISION -> {
            // Retry only a confirmed collision that made no writes.
            continue;
          }
          case CONTEXT_CONFLICT -> rejection = AuthErrorCode.TENANT_CONTEXT_CONFLICT;
          case INVALID, EXPIRED, REVOKED, REUSE_DETECTED ->
              rejection = AuthErrorCode.REFRESH_TOKEN_INVALID;
        }
        break;
      }
    } catch (RuntimeException exception) {
      // A transport failure can occur after a write. Never retry an uncertain outcome.
      BusinessException translated = translateOperationFailure(exception);
      if (translated.getErrorCode() == AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE) {
        throw translated;
      }
      throw new BusinessException(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    }
    throw new BusinessException(rejection);
  }

  public boolean revokeRefreshToken(String tokenValue) {

    validateTokenFormat(tokenValue);

    try {

      return repository.revokeFamily(hasher.hash(tokenValue), clock.instant());

    } catch (RuntimeException exception) {

      throw translateOperationFailure(exception);
    }
  }

  private static void validateUserId(Long userId) {

    if (userId == null || userId <= 0) {

      throw new IllegalArgumentException("User ID must be a positive integer.");
    }
  }

  private static void validateTokenFormat(String tokenValue) {

    if (!RefreshTokenGenerator.isValidToken(tokenValue)) {

      throw new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID);
    }
  }

  private static boolean isValidAt(Instant issuedAt, Instant expiresAt, Instant now) {

    return !now.isBefore(issuedAt) && now.isBefore(expiresAt);
  }

  private static BusinessException translateOperationFailure(RuntimeException exception) {

    if (isRedisInfrastructureFailure(exception)) {

      log.warn(
          "Refresh token operation failed due to a Redis "
              + "infrastructure error. Exception type: {}",
          exception.getClass().getSimpleName());

      return new BusinessException(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);
    }

    log.error(
        "Unexpected refresh token operation failure. " + "Exception type: {}",
        exception.getClass().getSimpleName());

    return new BusinessException(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);
  }

  private static boolean isRedisInfrastructureFailure(RuntimeException exception) {

    if (exception instanceof RedisConnectionFailureException
        || exception instanceof QueryTimeoutException) {

      return true;
    }

    if (exception instanceof RedisSystemException systemException) {

      return systemException.contains(SocketException.class)
          || systemException.contains(SocketTimeoutException.class)
          || systemException.contains(ClosedChannelException.class)
          || systemException.contains(RedisConnectionFailureException.class)
          || systemException.contains(QueryTimeoutException.class);
    }

    return false;
  }
}
