package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitResult;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("認証API Rate LimitingリポジトリRedis統合テスト")
class AuthRateLimitRepositoryIntegrationTest {

  private static final String REDIS_IMAGE = "redis:8.4.9-alpine";

  private static final int REDIS_PORT = 6379;

  private static final LimitPolicy POLICY = new LimitPolicy(3, Duration.ofMinutes(1));
  private static final DefaultRedisScript<Long> RAW_RATE_LIMIT_SCRIPT = createRawRateLimitScript();
  private static GenericContainer<?> redis;

  private static LettuceConnectionFactory connectionFactory;

  private static StringRedisTemplate redisTemplate;

  private static AuthRateLimitRepository repository;

  private String identifierHash;

  private String redisKey;

  @BeforeAll
  static void setUpRedis() {

    redis =
        new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE))
            .withExposedPorts(REDIS_PORT)
            .waitingFor(Wait.forListeningPort())
            .withStartupTimeout(Duration.ofSeconds(60));

    redis.start();

    connectionFactory =
        new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(REDIS_PORT));

    connectionFactory.afterPropertiesSet();

    redisTemplate = new StringRedisTemplate(connectionFactory);

    repository = new AuthRateLimitRepository(redisTemplate);
  }

  @BeforeEach
  void setUp() {

    identifierHash = UUID.randomUUID().toString().replace("-", "").repeat(2);

    redisKey = "auth:rate-limit:ip:signup:" + identifierHash;
  }

  @AfterEach
  void cleanUp() {

    redisTemplate.delete(redisKey);
  }

  @AfterAll
  static void tearDownRedis() {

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
  @DisplayName("初回リクエスト時に回数とTTLを設定する")
  void createsCounterOnFirstRequest() {

    RateLimitResult result = consume();

    assertThat(result.allowed()).isTrue();

    assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("1");

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(60000L);
  }

  @Test
  @DisplayName("リクエスト回数の上限まで許可する")
  void permitsRequestsUpToLimit() {

    for (int i = 0; i < 3; i++) {
      assertThat(consume().allowed()).isTrue();
    }

    assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("3");

    RateLimitResult rejected = consume();

    assertThat(rejected.allowed()).isFalse();

    assertThat(rejected.retryAfterMillis()).isPositive().isLessThanOrEqualTo(60000L);
  }

  @Test
  @DisplayName("後続リクエストによってTTLを延長しない")
  void preservesExpiration() {

    consume();

    redisTemplate.expire(redisKey, Duration.ofSeconds(30));

    assertThat(consume().allowed()).isTrue();

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(30000L);
  }

  @Test
  @DisplayName("制限超過時に回数とTTLを変更しない")
  void preservesCounterWhenRejected() {

    consume();
    consume();
    consume();

    redisTemplate.expire(redisKey, Duration.ofSeconds(30));

    RateLimitResult result = consume();

    assertThat(result.allowed()).isFalse();

    assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("3");

    assertThat(result.retryAfterMillis()).isPositive().isLessThanOrEqualTo(30000L);

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(30000L);
  }

  @Test
  @DisplayName("制限期間満了後に新しい期間を開始する")
  void startsNewWindowAfterExpiration() {

    consume();

    redisTemplate.expire(redisKey, Duration.ofMillis(100));

    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () -> {
          while (Boolean.TRUE.equals(redisTemplate.hasKey(redisKey))) {

            Thread.sleep(20);
          }
        });

    RateLimitResult result = consume();

    assertThat(result.allowed()).isTrue();

    assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("1");

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(60000L);
  }

  @Test
  @DisplayName("TTLが存在しない不正なKeyを拒否する")
  void rejectsCounterWithoutExpiration() {

    redisTemplate.opsForValue().set(redisKey, "1");

    assertThatThrownBy(this::consume).isInstanceOf(DataAccessException.class);

    assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("1");

    assertThat(redisTemplate.getExpire(redisKey)).isEqualTo(-1L);
  }

  @Test
  @DisplayName("不正なリクエスト回数を拒否する")
  void rejectsInvalidCounter() {

    redisTemplate.opsForValue().set(redisKey, "invalid", Duration.ofMinutes(1));

    assertThatThrownBy(this::consume).isInstanceOf(DataAccessException.class);

    assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("invalid");
  }

  @Test
  @DisplayName("不正なRedisデータ型を拒否する")
  void rejectsInvalidKeyType() {

    redisTemplate.opsForHash().put(redisKey, "count", "1");

    redisTemplate.expire(redisKey, Duration.ofMinutes(1));

    assertThatThrownBy(this::consume).isInstanceOf(DataAccessException.class);

    assertThat(redisTemplate.opsForHash().get(redisKey, "count")).isEqualTo("1");
  }

  private RateLimitResult consume() {

    return repository.consume(
        AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, identifierHash, POLICY);
  }

  @Test
  @DisplayName("APIごとにリクエスト回数を独立して管理する")
  void isolatesCountersByEndpoint() {

    String verifyKey = "auth:rate-limit:ip:verify-email:" + identifierHash;

    String resendKey = "auth:rate-limit:ip:resend-verification-code:" + identifierHash;

    try {

      for (int i = 0; i < POLICY.maxRequests(); i++) {

        assertThat(consume().allowed()).isTrue();
      }

      assertThat(consume().allowed()).isFalse();

      RateLimitResult verificationResult =
          repository.consume(
              AuthRateLimitEndpoint.VERIFY_EMAIL, RateLimitScope.IP, identifierHash, POLICY);

      RateLimitResult resendResult =
          repository.consume(
              AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE,
              RateLimitScope.IP,
              identifierHash,
              POLICY);

      assertThat(verificationResult.allowed()).isTrue();

      assertThat(resendResult.allowed()).isTrue();

      assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("3");

      assertThat(redisTemplate.opsForValue().get(verifyKey)).isEqualTo("1");

      assertThat(redisTemplate.opsForValue().get(resendKey)).isEqualTo("1");

    } finally {

      redisTemplate.delete(List.of(verifyKey, resendKey));
    }
  }

  @Test
  @DisplayName("IP単位とメールアドレス単位の回数を独立して管理する")
  void isolatesCountersByScope() {

    String emailKey = "auth:rate-limit:email:signup:" + identifierHash;

    try {

      for (int i = 0; i < POLICY.maxRequests(); i++) {

        assertThat(consume().allowed()).isTrue();
      }

      assertThat(consume().allowed()).isFalse();

      RateLimitResult emailResult =
          repository.consume(
              AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, identifierHash, POLICY);

      assertThat(emailResult.allowed()).isTrue();

      assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("3");

      assertThat(redisTemplate.opsForValue().get(emailKey)).isEqualTo("1");

    } finally {

      redisTemplate.delete(emailKey);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("異なる識別子のリクエスト回数を独立して管理する")
  void isolatesCountersByIdentifier(boolean emailScope) {

    RateLimitScope scope = emailScope ? RateLimitScope.EMAIL : RateLimitScope.IP;

    String anotherHash = UUID.randomUUID().toString().replace("-", "").repeat(2);

    String firstKey = "auth:rate-limit:" + scope.getKey() + ":signup:" + identifierHash;

    String secondKey = "auth:rate-limit:" + scope.getKey() + ":signup:" + anotherHash;

    try {

      for (int i = 0; i < POLICY.maxRequests(); i++) {

        RateLimitResult result =
            repository.consume(AuthRateLimitEndpoint.SIGNUP, scope, identifierHash, POLICY);

        assertThat(result.allowed()).isTrue();
      }

      RateLimitResult rejected =
          repository.consume(AuthRateLimitEndpoint.SIGNUP, scope, identifierHash, POLICY);

      assertThat(rejected.allowed()).isFalse();

      RateLimitResult permitted =
          repository.consume(AuthRateLimitEndpoint.SIGNUP, scope, anotherHash, POLICY);

      assertThat(permitted.allowed()).isTrue();

      assertThat(redisTemplate.opsForValue().get(firstKey)).isEqualTo("3");

      assertThat(redisTemplate.opsForValue().get(secondKey)).isEqualTo("1");

    } finally {

      redisTemplate.delete(List.of(firstKey, secondKey));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-1", "01", "1.5", "1e2", "2147483648", "9007199254740992", ""})
  @DisplayName("不正な形式または範囲のリクエスト回数を拒否する")
  void rejectsInvalidCounterValues(String value) {

    redisTemplate.opsForValue().set(redisKey, value, Duration.ofSeconds(30));

    assertThatThrownBy(this::consume).isInstanceOf(DataAccessException.class);

    assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo(value);

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(30000L);
  }

  @ParameterizedTest
  @CsvSource({
    "0, 60000",
    "-1, 60000",
    "01, 60000",
    "1.5, 60000",
    "2147483648, 60000",
    "invalid, 60000",
    "3, 0",
    "3, -1",
    "3, 01",
    "3, 1.5",
    "3, 9007199254740992",
    "3, invalid"
  })
  @DisplayName("Lua Scriptは不正な制限設定を拒否しRedisデータを変更しない")
  void rejectsInvalidLuaArguments(String maxRequests, String windowMillis) {

    redisTemplate.opsForValue().set(redisKey, "2", Duration.ofSeconds(30));

    assertThatThrownBy(
            () ->
                redisTemplate.execute(
                    RAW_RATE_LIMIT_SCRIPT, List.of(redisKey), maxRequests, windowMillis))
        .isInstanceOf(DataAccessException.class);

    assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("2");

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(30000L);
  }

  @Test
  @DisplayName("Lua Scriptは引数の数が不正な場合にデータを作成しない")
  void rejectsInvalidLuaArgumentCount() {

    assertThatThrownBy(() -> redisTemplate.execute(RAW_RATE_LIMIT_SCRIPT, List.of(redisKey), "3"))
        .isInstanceOf(DataAccessException.class);

    assertThatThrownBy(
            () ->
                redisTemplate.execute(
                    RAW_RATE_LIMIT_SCRIPT, List.of(redisKey), "3", "60000", "unexpected"))
        .isInstanceOf(DataAccessException.class);

    assertThat(redisTemplate.hasKey(redisKey)).isFalse();
  }

  @Test
  @DisplayName("Lua ScriptはKeyの数が不正な場合に処理を拒否する")
  void rejectsInvalidLuaKeyCount() {

    assertThatThrownBy(() -> redisTemplate.execute(RAW_RATE_LIMIT_SCRIPT, List.of(), "3", "60000"))
        .isInstanceOf(DataAccessException.class);

    assertThatThrownBy(
            () ->
                redisTemplate.execute(
                    RAW_RATE_LIMIT_SCRIPT, List.of(redisKey, redisKey), "3", "60000"))
        .isInstanceOf(DataAccessException.class);

    assertThat(redisTemplate.hasKey(redisKey)).isFalse();
  }

  @Test
  @DisplayName("Lua Scriptは空のKeyを拒否する")
  void rejectsEmptyLuaKey() {

    assertThatThrownBy(
            () -> redisTemplate.execute(RAW_RATE_LIMIT_SCRIPT, List.of(""), "3", "60000"))
        .isInstanceOf(DataAccessException.class);

    assertThat(redisTemplate.hasKey("")).isFalse();
  }

  @Test
  @DisplayName("100件の同時リクエストでも最大10件のみ許可する")
  void permitsExactlyTenConcurrentRequests() throws Exception {

    int totalRequests = 100;

    int maxRequests = 10;

    LimitPolicy concurrentPolicy = new LimitPolicy(maxRequests, Duration.ofMinutes(2));

    CountDownLatch readyLatch = new CountDownLatch(totalRequests);

    CountDownLatch startLatch = new CountDownLatch(1);

    List<Future<RateLimitResult>> futures = new ArrayList<>();

    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {

      for (int i = 0; i < totalRequests; i++) {

        Future<RateLimitResult> future =
            executor.submit(
                () -> {
                  readyLatch.countDown();

                  if (!startLatch.await(15, TimeUnit.SECONDS)) {

                    throw new IllegalStateException("Concurrent request start timed out.");
                  }

                  return repository.consume(
                      AuthRateLimitEndpoint.SIGNUP,
                      RateLimitScope.IP,
                      identifierHash,
                      concurrentPolicy);
                });

        futures.add(future);
      }

      try {

        assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();

      } finally {

        startLatch.countDown();
      }

      int allowedCount = 0;

      int rejectedCount = 0;

      for (Future<RateLimitResult> future : futures) {

        RateLimitResult result = future.get(15, TimeUnit.SECONDS);

        if (result.allowed()) {

          allowedCount++;

          assertThat(result.retryAfterMillis()).isZero();

        } else {

          rejectedCount++;

          assertThat(result.retryAfterMillis()).isPositive().isLessThanOrEqualTo(120000L);
        }
      }

      assertThat(allowedCount).isEqualTo(maxRequests);

      assertThat(rejectedCount).isEqualTo(totalRequests - maxRequests);

      assertThat(redisTemplate.opsForValue().get(redisKey)).isEqualTo("10");

      assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
          .isPositive()
          .isLessThanOrEqualTo(120000L);
    }
  }

  private static DefaultRedisScript<Long> createRawRateLimitScript() {

    DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    script.setLocation(new ClassPathResource("redis/auth-rate-limit.lua"));

    script.setResultType(Long.class);

    return script;
  }
}
