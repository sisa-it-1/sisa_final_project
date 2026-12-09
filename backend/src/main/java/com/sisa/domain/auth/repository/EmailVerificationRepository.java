package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.config.EmailVerificationProperties;
import com.sisa.domain.auth.verification.VerificationResult;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

@Repository
public class EmailVerificationRepository {

  private static final String KEY_PREFIX = "auth:email-verification:";

  private static final RedisScript<Long> ISSUE_SCRIPT =
      createScript("redis/issue-verification-code.lua");

  private static final RedisScript<Long> VERIFY_SCRIPT =
      createScript("redis/verify-email-code.lua");

  private final StringRedisTemplate redisTemplate;
  private final long ttlMillis;
  private final int maxAttempts;

  public EmailVerificationRepository(
      StringRedisTemplate redisTemplate, EmailVerificationProperties properties) {

    this.redisTemplate = redisTemplate;
    this.ttlMillis = properties.ttl().toMillis();
    this.maxAttempts = properties.maxAttempts();

    if (ttlMillis <= 0) {
      throw new IllegalArgumentException("Email verification TTL must be positive.");
    }

    if (maxAttempts <= 0) {
      throw new IllegalArgumentException("Maximum verification attempts must be positive.");
    }
  }

  public boolean save(long userId, String codeHash) {
    String key = createKey(userId);
    validateCodeHash(codeHash);

    Long result =
        redisTemplate.execute(ISSUE_SCRIPT, List.of(key), codeHash, Long.toString(ttlMillis));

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
