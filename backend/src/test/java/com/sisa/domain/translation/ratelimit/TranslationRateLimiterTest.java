package com.sisa.domain.translation.ratelimit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** Redis で回数を確認できないときに翻訳しないこと（Fail-Closed）を確認するテスト。Redis は使わない。 */
class TranslationRateLimiterTest {

  /** execute の結果を差し替えた StringRedisTemplate */
  private static StringRedisTemplate redisReturning(Long result) {
    return new StringRedisTemplate() {
      @Override
      public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
        @SuppressWarnings("unchecked")
        T value = (T) result;
        return value;
      }
    };
  }

  @Test
  void failsClosedWhenRedisIsUnavailable() {
    StringRedisTemplate brokenRedis =
        new StringRedisTemplate() {
          @Override
          public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
            throw new RedisConnectionFailureException("Redis is down");
          }
        };
    TranslationRateLimiter limiter = new TranslationRateLimiter(brokenRedis);

    assertThatThrownBy(() -> limiter.acquire(1L))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE);
  }

  @Test
  void failsClosedWhenRedisReturnsNoResult() {
    TranslationRateLimiter limiter = new TranslationRateLimiter(redisReturning(null));

    assertThatThrownBy(() -> limiter.acquire(1L))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE);
  }

  @Test
  void failsClosedWhenRedisReturnsUnexpectedResult() {
    TranslationRateLimiter limiter = new TranslationRateLimiter(redisReturning(2L));

    assertThatThrownBy(() -> limiter.acquire(1L))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE);
  }

  @Test
  void rejectsWhenRedisSaysLimitIsReached() {
    TranslationRateLimiter limiter = new TranslationRateLimiter(redisReturning(0L));

    assertThatThrownBy(() -> limiter.acquire(1L))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMITED);
  }

  @Test
  void rejectsInvalidSettings() {
    StringRedisTemplate redis = redisReturning(1L);

    assertThatThrownBy(() -> new TranslationRateLimiter(redis, 0, Duration.ofMinutes(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TranslationRateLimiter(redis, 5, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
