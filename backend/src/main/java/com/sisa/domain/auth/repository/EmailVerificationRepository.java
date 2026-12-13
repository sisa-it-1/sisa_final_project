package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.config.EmailVerificationProperties;
import com.sisa.domain.auth.verification.VerificationResendResult;
import com.sisa.domain.auth.verification.VerificationResult;
import java.time.Duration;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

@Repository
public class EmailVerificationRepository {

  private static final String KEY_PREFIX = "auth:email-verification:";

  private static final String COOLDOWN_KEY_PREFIX = "auth:email-verification:cooldown:";

  private static final String RESEND_COUNT_KEY_PREFIX = "auth:email-verification:resend-count:";

  private static final long MAX_SAFE_LUA_INTEGER = 9_007_199_254_740_991L;

  private static final RedisScript<Long> ISSUE_SCRIPT =
      createScript("redis/issue-verification-code.lua");

  private static final RedisScript<Long> RESEND_SCRIPT =
      createScript("redis/resend-verification-code.lua");

  private static final RedisScript<Long> VERIFY_SCRIPT =
      createScript("redis/verify-email-code.lua");

  private final StringRedisTemplate redisTemplate;

  private final long ttlMillis;
  private final int maxAttempts;

  private final long resendCooldownMillis;
  private final long resendWindowMillis;
  private final int maxResends;

  public EmailVerificationRepository(
      StringRedisTemplate redisTemplate, EmailVerificationProperties properties) {

    this.redisTemplate = redisTemplate;

    this.ttlMillis = validateDuration(properties.ttl(), "Email verification TTL");

    this.maxAttempts = properties.maxAttempts();

    this.resendCooldownMillis =
        validateDuration(properties.resendCooldown(), "Verification resend cooldown");

    this.resendWindowMillis =
        validateDuration(properties.resendWindow(), "Verification resend window");

    this.maxResends = properties.maxResends();

    if (maxAttempts <= 0) {
      throw new IllegalArgumentException("Maximum verification attempts must be positive.");
    }

    if (maxResends <= 0) {
      throw new IllegalArgumentException("Maximum verification resends must be positive.");
    }
  }

  public boolean save(long userId, String codeHash) {

    List<String> keys = createIssueKeys(userId);

    validateCodeHash(codeHash);

    Long result =
        redisTemplate.execute(
            ISSUE_SCRIPT,
            keys,
            codeHash,
            Long.toString(ttlMillis),
            Long.toString(resendCooldownMillis));

    if (result == null) {
      throw new IllegalStateException("Email verification issue script returned no result.");
    }

    return switch (Math.toIntExact(result)) {
      case 0 -> false;
      case 1 -> true;
      default ->
          throw new IllegalStateException("Unexpected email verification issue result: " + result);
    };
  }

  public VerificationResendResult resend(long userId, String codeHash) {

    List<String> keys = createIssueKeys(userId);

    validateCodeHash(codeHash);

    Long result =
        redisTemplate.execute(
            RESEND_SCRIPT,
            keys,
            codeHash,
            Long.toString(ttlMillis),
            Long.toString(resendCooldownMillis),
            Long.toString(resendWindowMillis),
            Integer.toString(maxResends));

    if (result == null) {
      throw new IllegalStateException("Email verification resend script returned no result.");
    }

    return switch (Math.toIntExact(result)) {
      case 0 -> VerificationResendResult.SUCCESS;
      case 1 -> VerificationResendResult.DUPLICATE_CODE;
      case 2 -> VerificationResendResult.COOLDOWN;
      case 3 -> VerificationResendResult.LIMIT_EXCEEDED;
      default ->
          throw new IllegalStateException("Unexpected email verification resend result: " + result);
    };
  }

  public VerificationResult verify(long userId, String codeHash) {

    String key = createKey(userId);

    validateCodeHash(codeHash);

    Long result =
        redisTemplate.execute(VERIFY_SCRIPT, List.of(key), codeHash, Integer.toString(maxAttempts));

    if (result == null) {
      throw new IllegalStateException("Email verification script returned no result.");
    }

    return switch (Math.toIntExact(result)) {
      case 0 -> VerificationResult.SUCCESS;
      case 1 -> VerificationResult.INVALID_CODE;
      case 2 -> VerificationResult.EXPIRED_OR_NOT_FOUND;
      case 3 -> VerificationResult.ATTEMPTS_EXCEEDED;
      default -> throw new IllegalStateException("Unexpected email verification result: " + result);
    };
  }

  private static String createKey(long userId) {
    if (userId <= 0) {
      throw new IllegalArgumentException("User ID must be positive.");
    }

    return KEY_PREFIX + userId;
  }

  private static List<String> createIssueKeys(long userId) {

    String key = createKey(userId);

    return List.of(key, COOLDOWN_KEY_PREFIX + userId, RESEND_COUNT_KEY_PREFIX + userId);
  }

  private static long validateDuration(Duration duration, String name) {

    if (duration == null || duration.isNegative() || duration.isZero()) {
      throw new IllegalArgumentException(name + " must be positive.");
    }

    long millis = duration.toMillis();

    if (millis <= 0 || millis > MAX_SAFE_LUA_INTEGER) {
      throw new IllegalArgumentException(name + " is outside the supported millisecond range.");
    }

    return millis;
  }

  private static void validateCodeHash(String codeHash) {
    if (codeHash == null || !codeHash.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException(
          "Verification code HMAC must contain 64 hexadecimal characters.");
    }
  }

  private static RedisScript<Long> createScript(String path) {

    DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    script.setLocation(new ClassPathResource(path));
    script.setResultType(Long.class);

    return script;
  }
}
