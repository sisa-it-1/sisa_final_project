package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.config.GoogleChallengeProperties;
import com.sisa.domain.auth.google.GoogleChallengePurpose;
import java.time.Duration;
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
public class GoogleChallengeRepository {

  private static final String KEY_PREFIX = "auth:google:challenge:v1:";

  private static final RedisScript<Long> CONSUME_SCRIPT = createConsumeScript();

  private final StringRedisTemplate redisTemplate;

  public boolean save(
      String challengeIdHash, String nonceHash, GoogleChallengePurpose purpose, Duration ttl) {

    if (!GoogleChallengeProperties.isSupportedTtl(ttl)) {

      throw new IllegalArgumentException("Invalid Google challenge TTL.");
    }

    String key = createKey(challengeIdHash);

    String value = createValue(nonceHash, purpose);

    Boolean result = redisTemplate.opsForValue().setIfAbsent(key, value, ttl);

    if (result == null) {

      throw new IllegalStateException("Google challenge save returned no result.");
    }

    return result;
  }

  public boolean consume(String challengeIdHash, String nonceHash, GoogleChallengePurpose purpose) {

    String key = createKey(challengeIdHash);

    String expectedValue = createValue(nonceHash, purpose);

    Long result = redisTemplate.execute(CONSUME_SCRIPT, List.of(key), expectedValue);

    if (result == null) {

      throw new IllegalStateException("Google challenge consume returned no result.");
    }

    if (result == 1L) {

      return true;
    }

    if (result == 0L) {

      return false;
    }

    throw new IllegalStateException("Unexpected Google challenge consume result.");
  }

  private static String createKey(String challengeIdHash) {

    validateHash(challengeIdHash);

    return KEY_PREFIX + challengeIdHash;
  }

  private static String createValue(String nonceHash, GoogleChallengePurpose purpose) {

    Objects.requireNonNull(purpose, "Google challenge purpose must not be null.");

    validateHash(nonceHash);

    return purpose.name() + ":" + nonceHash;
  }

  private static void validateHash(String hash) {

    if (hash == null || !hash.matches("[0-9a-f]{64}")) {

      throw new IllegalArgumentException("Invalid Google challenge hash.");
    }
  }

  private static RedisScript<Long> createConsumeScript() {

    DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    script.setLocation(new ClassPathResource("redis/google-challenge-consume.lua"));

    script.setResultType(Long.class);

    return script;
  }
}
