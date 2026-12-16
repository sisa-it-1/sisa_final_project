package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.google.GoogleChallengePurpose;
import com.sisa.domain.auth.google.GoogleChallengeSecrets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("Google Challenge Repository Redis統合テスト")
class GoogleChallengeRepositoryIntegrationTest {

  private static final String REDIS_IMAGE = "redis:8.4.9-alpine";

  private static final int REDIS_PORT = 6379;

  private static final Duration TTL = Duration.ofMinutes(5);

  private static final String KEY_PREFIX = "auth:google:challenge:v1:";

  private static final String CHALLENGE_HASH = "a".repeat(64);

  private static final String NONCE_HASH = "b".repeat(64);

  private static final String OTHER_HASH = "c".repeat(64);

  private static final String KEY = KEY_PREFIX + CHALLENGE_HASH;

  private static final String OTHER_KEY = KEY_PREFIX + OTHER_HASH;

  private static final String VALUE = "LOGIN:" + NONCE_HASH;

  private static GenericContainer<?> redis;

  private static LettuceConnectionFactory connectionFactory;

  private static StringRedisTemplate template;

  private static GoogleChallengeRepository repository;

  @BeforeAll
  static void startRedis() {

    redis =
        new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE))
            .withExposedPorts(REDIS_PORT)
            .waitingFor(Wait.forListeningPort())
            .withStartupTimeout(Duration.ofSeconds(60));

    redis.start();

    connectionFactory =
        new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(REDIS_PORT));

    connectionFactory.afterPropertiesSet();

    template = new StringRedisTemplate(connectionFactory);

    repository = new GoogleChallengeRepository(template);
  }

  @AfterEach
  void cleanUp() {

    template.delete(List.of(KEY, OTHER_KEY));
  }

  @AfterAll
  static void stopRedis() {

    try {

      if (connectionFactory != null) {

        connectionFactory.destroy();
      }

    } finally {

      if (redis != null) {

        redis.stop();
      }
    }
  }

  @Test
  @DisplayName("ChallengeのハッシュとTTLのみを保存する")
  void storesHashAndTtl() {

    GoogleChallengeSecrets secrets = new GoogleChallengeSecrets();

    String challengeId = secrets.generate();

    String nonce = secrets.generate();

    String challengeHash = secrets.hash(challengeId);

    String nonceHash = secrets.hash(nonce);

    String key = KEY_PREFIX + challengeHash;

    try {

      assertThat(repository.save(challengeHash, nonceHash, GoogleChallengePurpose.LOGIN, TTL))
          .isTrue();

      assertThat(template.opsForValue().get(key))
          .isEqualTo("LOGIN:" + nonceHash)
          .doesNotContain(challengeId, nonce);

      assertThat(template.hasKey(KEY_PREFIX + challengeId)).isFalse();

      assertThat(template.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 300000L);

    } finally {

      template.delete(key);
    }
  }

  @Test
  @DisplayName("同一Challenge IDの保存で既存値とTTLを変更しない")
  void doesNotOverwriteExistingChallenge() {

    saveChallenge();

    Long before = template.getExpire(KEY, TimeUnit.MILLISECONDS);

    assertThat(
            repository.save(
                CHALLENGE_HASH, OTHER_HASH, GoogleChallengePurpose.LINK, Duration.ofSeconds(1)))
        .isFalse();

    assertThat(template.opsForValue().get(KEY)).isEqualTo(VALUE);

    assertThat(template.getExpire(KEY, TimeUnit.MILLISECONDS)).isBetween(240000L, before);
  }

  @Test
  @DisplayName("Nonce不一致時はChallengeとTTLを変更しない")
  void rejectsMismatchedNonce() {

    saveChallenge();

    Long before = template.getExpire(KEY, TimeUnit.MILLISECONDS);

    assertThat(repository.consume(CHALLENGE_HASH, OTHER_HASH, GoogleChallengePurpose.LOGIN))
        .isFalse();

    assertThat(template.opsForValue().get(KEY)).isEqualTo(VALUE);

    assertThat(template.getExpire(KEY, TimeUnit.MILLISECONDS)).isBetween(1L, before);

    assertThat(consumeChallenge()).isTrue();
  }

  @Test
  @DisplayName("異なる用途のChallengeを消費できない")
  void rejectsMismatchedPurpose() {

    saveChallenge();

    assertThat(repository.consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LINK))
        .isFalse();

    assertThat(template.opsForValue().get(KEY)).isEqualTo(VALUE);

    assertThat(consumeChallenge()).isTrue();
  }

  @Test
  @DisplayName("異なるChallenge IDでは既存Challengeを消費できない")
  void rejectsMismatchedChallengeId() {

    saveChallenge();

    assertThat(repository.consume(OTHER_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN)).isFalse();

    assertThat(template.hasKey(KEY)).isTrue();

    assertThat(template.hasKey(OTHER_KEY)).isFalse();
  }

  @Test
  @DisplayName("正常なChallengeは一回限り消費できる")
  void consumesExactlyOnce() {

    saveChallenge();

    assertThat(consumeChallenge()).isTrue();

    assertThat(template.hasKey(KEY)).isFalse();

    assertThat(consumeChallenge()).isFalse();
  }

  @Test
  @Timeout(15)
  @DisplayName("有効期限が切れたChallengeを拒否する")
  void rejectsExpiredChallenge() throws Exception {

    assertThat(
            repository.save(
                CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, Duration.ofSeconds(1)))
        .isTrue();

    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

    while (Boolean.TRUE.equals(template.hasKey(KEY)) && System.nanoTime() < deadline) {

      Thread.sleep(50);
    }

    assertThat(template.hasKey(KEY)).isFalse();

    assertThat(consumeChallenge()).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"WRONG_TYPE", "MISSING_TTL", "MALFORMED_RECORD", "EXCESSIVE_TTL"})
  @DisplayName("Redisデータの異常を正常な認証結果に変換しない")
  void rejectsCorruptedData(String corruption) {

    switch (corruption) {
      case "WRONG_TYPE" -> {
        template.opsForList().rightPush(KEY, VALUE);

        template.expire(KEY, TTL);
      }

      case "MISSING_TTL" -> template.opsForValue().set(KEY, VALUE);

      case "MALFORMED_RECORD" -> template.opsForValue().set(KEY, "INVALID:" + NONCE_HASH, TTL);

      case "EXCESSIVE_TTL" -> template.opsForValue().set(KEY, VALUE, Duration.ofMinutes(10));

      default -> throw new IllegalArgumentException("Unknown corruption scenario.");
    }

    assertThatThrownBy(this::consumeChallenge).isInstanceOf(IllegalStateException.class);

    assertThat(template.hasKey(KEY)).isTrue();
  }

  @Test
  @Timeout(30)
  @DisplayName("32件の同時消費でも1件のみ成功する")
  void consumesExactlyOnceConcurrently() throws Exception {

    saveChallenge();

    int requestCount = 32;

    ExecutorService executor = Executors.newFixedThreadPool(requestCount);

    CountDownLatch ready = new CountDownLatch(requestCount);

    CountDownLatch start = new CountDownLatch(1);

    List<Future<Boolean>> futures = new ArrayList<>();

    try {

      for (int index = 0; index < requestCount; index++) {

        futures.add(
            executor.submit(
                () -> {
                  ready.countDown();

                  if (!start.await(10, TimeUnit.SECONDS)) {

                    throw new IllegalStateException("Concurrent test start timed out.");
                  }

                  return consumeChallenge();
                }));
      }

      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      List<Boolean> results = new ArrayList<>();

      for (Future<Boolean> future : futures) {

        results.add(future.get(10, TimeUnit.SECONDS));
      }

      assertThat(results).hasSize(requestCount);

      assertThat(results).filteredOn(Boolean.TRUE::equals).hasSize(1);

      assertThat(results).filteredOn(Boolean.FALSE::equals).hasSize(requestCount - 1);

      assertThat(template.hasKey(KEY)).isFalse();

    } finally {

      start.countDown();

      executor.shutdownNow();

      executor.awaitTermination(5, TimeUnit.SECONDS);
    }
  }

  @Test
  @DisplayName("Lua Scriptの不正な引数ではChallengeを変更しない")
  void rejectsInvalidLuaArguments() {

    saveChallenge();

    DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    script.setLocation(new ClassPathResource("redis/google-challenge-consume.lua"));

    script.setResultType(Long.class);

    assertThat(template.execute(script, List.of(KEY), "LOGIN:invalid")).isEqualTo(-1L);

    assertThat(template.execute(script, List.of(KEY), "INVALID:" + NONCE_HASH)).isEqualTo(-1L);

    assertThat(template.execute(script, List.of(KEY, OTHER_KEY), VALUE)).isEqualTo(-1L);

    assertThat(template.execute(script, List.of(KEY), VALUE, VALUE)).isEqualTo(-1L);

    assertThat(template.execute(script, List.of("invalid:key"), VALUE)).isEqualTo(-1L);

    assertThat(template.execute(script, List.of(KEY_PREFIX + "invalid"), VALUE)).isEqualTo(-1L);

    assertThat(template.opsForValue().get(KEY)).isEqualTo(VALUE);

    assertThat(consumeChallenge()).isTrue();
  }

  private void saveChallenge() {

    assertThat(repository.save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL))
        .isTrue();
  }

  private boolean consumeChallenge() {

    return repository.consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN);
  }
}
