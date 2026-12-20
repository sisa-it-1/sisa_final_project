package com.sisa.domain.translation.ratelimit;

import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 翻訳の呼び出し回数を、ログインした利用者ごとに制限する（分あたり5回、投稿・コメント・業務報告・業務指示の翻訳の合計）。
 *
 * <p>Redis と Lua で数える。認証用の Rate Limiter とは別に、翻訳だけで使う。上限を超えたら 429（TRN_RATE_LIMITED）。 Redis
 * で回数を確認できない場合は翻訳しない（Fail-Closed、503 TRN_RATE_LIMIT_UNAVAILABLE）。
 */
@Slf4j
@Component
public class TranslationRateLimiter {

  static final int MAX_REQUESTS = 5;
  static final Duration WINDOW = Duration.ofMinutes(1);

  private static final String KEY_PREFIX = "trn:rate-limit:";
  private static final RedisScript<Long> SCRIPT = createScript();

  private final StringRedisTemplate redisTemplate;
  private final int maxRequests;
  private final Duration window;

  @Autowired
  public TranslationRateLimiter(StringRedisTemplate redisTemplate) {
    this(redisTemplate, MAX_REQUESTS, WINDOW);
  }

  /** テストで回数と期間を変えるためのコンストラクタ */
  TranslationRateLimiter(StringRedisTemplate redisTemplate, int maxRequests, Duration window) {
    this.redisTemplate = Objects.requireNonNull(redisTemplate);
    if (maxRequests < 1) {
      throw new IllegalArgumentException("maxRequests must be positive.");
    }
    if (window == null || window.toMillis() < 1) {
      throw new IllegalArgumentException("window must be at least 1 millisecond.");
    }
    this.maxRequests = maxRequests;
    this.window = window;
  }

  /** 翻訳を1回分数える。権限を確認した後、翻訳を呼ぶ前に使う */
  public void acquire(Long userId) {
    Objects.requireNonNull(userId, "userId must not be null.");
    Long result;
    try {
      result =
          redisTemplate.execute(
              SCRIPT,
              List.of(KEY_PREFIX + userId),
              Integer.toString(maxRequests),
              Long.toString(window.toMillis()));
    } catch (RuntimeException exception) {
      // 利用者の情報や原文はログに出さない
      log.warn("Translation rate limit check failed: {}", exception.getClass().getSimpleName());
      throw new BusinessException(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE);
    }
    if (result == null || (result != 0L && result != 1L)) {
      log.warn("Translation rate limit check returned an unexpected result.");
      throw new BusinessException(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE);
    }
    if (result == 0L) {
      throw new BusinessException(TranslationErrorCode.RATE_LIMITED);
    }
  }

  private static RedisScript<Long> createScript() {
    DefaultRedisScript<Long> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/translation-rate-limit.lua"));
    script.setResultType(Long.class);
    return script;
  }
}
