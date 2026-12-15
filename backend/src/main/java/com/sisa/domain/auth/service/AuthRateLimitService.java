package com.sisa.domain.auth.service;

import com.sisa.domain.auth.config.AuthRateLimitProperties;
import com.sisa.domain.auth.config.AuthRateLimitProperties.EndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitIdentifierHasher;
import com.sisa.domain.auth.ratelimit.RateLimitResult;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import com.sisa.domain.auth.repository.AuthRateLimitRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.global.error.BusinessException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthRateLimitService {

  private final AuthRateLimitProperties properties;

  private final RateLimitIdentifierHasher identifierHasher;

  private final AuthRateLimitRepository rateLimitRepository;

  public void checkIp(AuthRateLimitEndpoint endpoint, String normalizedIp) {

    check(endpoint, RateLimitScope.IP, normalizedIp);
  }

  public void checkEmail(AuthRateLimitEndpoint endpoint, String email) {

    if (email == null || email.isBlank()) {

      throw new IllegalArgumentException("Email must not be blank.");
    }

    String normalizedEmail = User.normalizeEmail(email);

    check(endpoint, RateLimitScope.EMAIL, normalizedEmail);
  }

  private void check(
      AuthRateLimitEndpoint endpoint, RateLimitScope scope, String normalizedIdentifier) {

    Objects.requireNonNull(endpoint, "Endpoint must not be null.");

    Objects.requireNonNull(scope, "Scope must not be null.");

    LimitPolicy limitPolicy = resolveLimitPolicy(endpoint, scope);

    String identifierHash = identifierHasher.hash(endpoint, scope, normalizedIdentifier);

    RateLimitResult result = consume(endpoint, scope, identifierHash, limitPolicy);

    if (!result.allowed()) {

      throw new AuthRateLimitExceededException(result.retryAfterSeconds());
    }
  }

  private LimitPolicy resolveLimitPolicy(AuthRateLimitEndpoint endpoint, RateLimitScope scope) {

    return switch (endpoint) {
      case SIGNUP -> resolveEndpointScope(properties.signup(), scope);

      case VERIFY_EMAIL -> resolveEndpointScope(properties.verifyEmail(), scope);

      case RESEND_VERIFICATION_CODE ->
          resolveEndpointScope(properties.resendVerificationCode(), scope);

      case LOGIN -> resolveEndpointScope(properties.login(), scope);

      case REFRESH -> {
        if (scope != RateLimitScope.IP) {

          throw new IllegalArgumentException("Refresh endpoint supports IP rate limiting only.");
        }

        yield properties.refresh().ip();
      }

      case LOGOUT -> {
        if (scope != RateLimitScope.IP) {

          throw new IllegalArgumentException("Logout endpoint supports IP rate limiting only.");
        }

        yield properties.logout().ip();
      }
    };
  }

  private static LimitPolicy resolveEndpointScope(EndpointPolicy policy, RateLimitScope scope) {

    return switch (scope) {
      case IP -> policy.ip();

      case EMAIL -> policy.email();
    };
  }

  private RateLimitResult consume(
      AuthRateLimitEndpoint endpoint,
      RateLimitScope scope,
      String identifierHash,
      LimitPolicy policy) {

    try {

      return rateLimitRepository.consume(endpoint, scope, identifierHash, policy);

    } catch (RedisConnectionFailureException
        | QueryTimeoutException
        | RedisSystemException exception) {

      if (exception instanceof RedisSystemException systemException
          && !isRedisInfrastructureFailure(systemException)) {

        throw exception;
      }

      log.warn(
          "Auth rate limit check failed due to a Redis infrastructure error."
              + " Endpoint: {}, scope: {}, exception type: {}",
          endpoint,
          scope,
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE);
    }
  }

  private static boolean isRedisInfrastructureFailure(RedisSystemException exception) {

    return exception.contains(SocketException.class)
        || exception.contains(SocketTimeoutException.class)
        || exception.contains(ClosedChannelException.class)
        || exception.contains(RedisConnectionFailureException.class)
        || exception.contains(QueryTimeoutException.class);
  }
}
