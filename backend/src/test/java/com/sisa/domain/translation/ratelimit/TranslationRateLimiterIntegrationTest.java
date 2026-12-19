package com.sisa.domain.translation.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 実際の Redis（Testcontainers）で、翻訳の呼び出し回数の数え方を確認するテスト。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class TranslationRateLimiterIntegrationTest {

  @Autowired private TranslationRateLimiter limiter;
  @Autowired private StringRedisTemplate redisTemplate;

  private final List<Long> usedUserIds = new ArrayList<>();

  /** ほかのテストと重ならない利用者 ID を作る */
  private Long newUserId() {
    Long userId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    usedUserIds.add(userId);
    return userId;
  }

  @AfterEach
  void tearDown() {
    usedUserIds.forEach(userId -> redisTemplate.delete("trn:rate-limit:" + userId));
  }

  @Test
  void allowsFiveRequestsAndRejectsTheSixth() {
    Long userId = newUserId();

    for (int i = 0; i < TranslationRateLimiter.MAX_REQUESTS; i++) {
      assertThatCode(() -> limiter.acquire(userId)).doesNotThrowAnyException();
    }

    assertThatThrownBy(() -> limiter.acquire(userId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMITED);
  }

  @Test
  void setsExpirationOfOneMinute() {
    Long userId = newUserId();

    limiter.acquire(userId);

    Long ttl = redisTemplate.getExpire("trn:rate-limit:" + userId);
    assertThat(ttl).isBetween(1L, 60L);
  }

  @Test
  void countsEachUserSeparately() {
    Long userA = newUserId();
    Long userB = newUserId();

    for (int i = 0; i < TranslationRateLimiter.MAX_REQUESTS; i++) {
      limiter.acquire(userA);
    }

    assertThatCode(() -> limiter.acquire(userB)).doesNotThrowAnyException();
  }

  @Test
  void allowsAgainAfterTheWindow() throws InterruptedException {
    TranslationRateLimiter shortLimiter =
        new TranslationRateLimiter(redisTemplate, 1, Duration.ofMillis(300));
    Long userId = newUserId();

    shortLimiter.acquire(userId);
    assertThatThrownBy(() -> shortLimiter.acquire(userId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMITED);

    Thread.sleep(500);

    assertThatCode(() -> shortLimiter.acquire(userId)).doesNotThrowAnyException();
  }

  @Test
  void doesNotExtendTheWindowWhenRejected() throws InterruptedException {
    TranslationRateLimiter shortLimiter =
        new TranslationRateLimiter(redisTemplate, 1, Duration.ofMillis(600));
    Long userId = newUserId();

    shortLimiter.acquire(userId);
    Thread.sleep(300);
    assertThatThrownBy(() -> shortLimiter.acquire(userId)).isInstanceOf(BusinessException.class);

    // 拒否しても期限は延びないので、最初の呼び出しから 600ms 後には再び使える
    Thread.sleep(500);

    assertThatCode(() -> shortLimiter.acquire(userId)).doesNotThrowAnyException();
  }

  @Test
  void failsClosedWhenTheKeyHasAnotherType() {
    Long userId = newUserId();
    redisTemplate.opsForList().leftPush("trn:rate-limit:" + userId, "unexpected");

    assertThatThrownBy(() -> limiter.acquire(userId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE);
  }
}
