package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitResult;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AuthRateLimitRepository {

  private static final String KEY_PREFIX = "auth:rate-limit:";

  private static final long MAX_SAFE_LUA_INTEGER = 9_007_199_254_740_991L;

  private static final RedisScript<Long> RATE_LIMIT_SCRIPT = createScript();

  private final StringRedisTemplate redisTemplate;

  public RateLimitResult consume(
      AuthRateLimitEndpoint endpoint,
      RateLimitScope scope,
      String identifierHash,
      LimitPolicy policy) {

    validatePolicy(policy);

    String key = createKey(endpoint, scope, identifierHash);

    Long result =
        redisTemplate.execute(
            RATE_LIMIT_SCRIPT,
            List.of(key),
            Integer.toString(policy.maxRequests()),
            Long.toString(policy.window().toMillis()));

    if (result == null) {
      throw new IllegalStateException("Rate limit script returned no result.");
    }

    if (result == 0) {
      return RateLimitResult.permitted();
    }

    if (result < 0 || result > MAX_SAFE_LUA_INTEGER) {
      throw new IllegalStateException("Unexpected rate limit script result.");
    }

    return RateLimitResult.rejected(result);
  }

  private static String createKey(
      AuthRateLimitEndpoint endpoint, RateLimitScope scope, String identifierHash) {

    Objects.requireNonNull(endpoint, "Endpoint must not be null.");
    Objects.requireNonNull(scope, "Scope must not be null.");

    if (identifierHash == null || !identifierHash.matches("[0-9a-f]{64}")) {

      throw new IllegalArgumentException(
          "Rate limit identifier HMAC must contain 64 hexadecimal characters.");
    }

    return KEY_PREFIX + scope.getKey() + ":" + endpoint.getKey() + ":" + identifierHash;
  }

  private static void validatePolicy(LimitPolicy policy) {

    Objects.requireNonNull(policy, "Rate limit policy must not be null.");

    if (policy.maxRequests() <= 0) {
      throw new IllegalArgumentException("Maximum rate limit requests must be positive.");
    }

    if (policy.window() == null || !policy.isWindowValid()) {
      throw new IllegalArgumentException("Rate limit window is outside the supported range.");
    }
  }

  private static RedisScript<Long> createScript() {

    DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    script.setLocation(new ClassPathResource("redis/auth-rate-limit.lua"));

    script.setResultType(Long.class);

    return script;
  }
}
