package com.sisa.domain.auth.service;

import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenRepository;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenMetadata;
import com.sisa.domain.auth.token.VerifiedRefreshToken;
import com.sisa.global.error.BusinessException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.time.Clock;
import java.time.Instant;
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

  private final RefreshTokenRepository repository;

  private final Clock clock;

  public RefreshTokenService(
      RefreshTokenProperties properties,
      RefreshTokenGenerator generator,
      RefreshTokenHasher hasher,
      RefreshTokenRepository repository,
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

        Instant issuedAt = clock.instant();

        Instant expiresAt = issuedAt.plus(properties.ttl());

        RefreshTokenMetadata metadata =
            new RefreshTokenMetadata(userId, familyId, issuedAt, expiresAt);

        if (repository.save(tokenHash, metadata)) {

          if (!clock.instant().isBefore(expiresAt)) {

            throw new IllegalStateException("Refresh token expired during issuance.");
          }

          return new IssuedRefreshToken(tokenValue, familyId, issuedAt, expiresAt);
        }
      }

      throw new IllegalStateException("Refresh token issuance attempts exhausted.");

    } catch (RuntimeException exception) {

      throw translateOperationFailure(exception);
    }
  }

  public VerifiedRefreshToken verifyRefreshToken(String tokenValue) {

    validateTokenFormat(tokenValue);

    Optional<VerifiedRefreshToken> result;

    try {

      String tokenHash = hasher.hash(tokenValue);

      result =
          repository
              .find(tokenHash)
              .filter(metadata -> isValidAt(metadata, clock.instant()))
              .map(
                  metadata ->
                      new VerifiedRefreshToken(
                          metadata.userId(),
                          metadata.familyId(),
                          metadata.issuedAt(),
                          metadata.expiresAt()));

    } catch (RuntimeException exception) {

      throw translateOperationFailure(exception);
    }

    return result.orElseThrow(() -> new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID));
  }

  public boolean revokeRefreshToken(String tokenValue) {

    validateTokenFormat(tokenValue);

    try {

      String tokenHash = hasher.hash(tokenValue);

      return repository.delete(tokenHash);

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

  private static boolean isValidAt(RefreshTokenMetadata metadata, Instant now) {

    return !metadata.issuedAt().isAfter(now) && now.isBefore(metadata.expiresAt());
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
