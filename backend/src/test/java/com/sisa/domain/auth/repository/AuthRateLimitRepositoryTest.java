package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitResult;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("認証API Rate LimitingリポジトリRedis統合テスト")
class AuthRateLimitRepositoryIntegrationTest {

  private static final String REDIS_IMAGE = "redis:8.4.9-alpine";

  private static final int REDIS_PORT = 6379;

  private static final LimitPolicy POLICY = new LimitPolicy(3, Duration.ofMinutes(1));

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
}
