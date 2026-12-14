package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenMetadata;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("Refresh TokenリポジトリRedis統合テスト")
class RefreshTokenRepositoryIntegrationTest {

  private static final String REDIS_IMAGE = "redis:8.4.9-alpine";

  private static final int REDIS_PORT = 6379;

  private static final Duration TTL = Duration.ofMinutes(1);

  private static final String KEY_PREFIX = "auth:refresh-token:v1:";

  private static GenericContainer<?> redis;

  private static LettuceConnectionFactory connectionFactory;

  private static StringRedisTemplate redisTemplate;

  private static RefreshTokenRepository repository;

  private String rawToken;

  private String tokenHash;

  private String redisKey;

  private RefreshTokenMetadata metadata;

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

    repository = new RefreshTokenRepository(redisTemplate);
  }

  @BeforeEach
  void setUp() {

    RefreshTokenGenerator generator = new RefreshTokenGenerator(new SecureRandom());

    RefreshTokenHasher hasher = new RefreshTokenHasher();

    rawToken = generator.generate();

    tokenHash = hasher.hash(rawToken);

    redisKey = KEY_PREFIX + tokenHash;

    Instant issuedAt = Instant.parse("2026-12-13T07:00:00Z");

    metadata = new RefreshTokenMetadata(1L, UUID.randomUUID(), issuedAt, issuedAt.plus(TTL));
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
  @DisplayName("Refresh TokenをTTL付きで保存する")
  void savesTokenWithTtl() {

    assertThat(repository.save(tokenHash, metadata)).isTrue();

    assertThat(redisTemplate.hasKey(redisKey)).isTrue();

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(TTL.toMillis());
  }

  @Test
  @DisplayName("保存したMetadataを取得する")
  void findsSavedMetadata() {

    repository.save(tokenHash, metadata);

    assertThat(repository.find(tokenHash)).contains(metadata);
  }

  @Test
  @DisplayName("Token原文をRedisに保存しない")
  void doesNotStoreRawToken() {

    repository.save(tokenHash, metadata);

    String storedValue = redisTemplate.opsForValue().get(redisKey);

    assertThat(redisKey).doesNotContain(rawToken);

    assertThat(storedValue).isNotNull().doesNotContain(rawToken);

    JsonNode json = JsonMapper.builder().build().readTree(storedValue);

    assertThat(json.size()).isEqualTo(4);

    assertThat(json.path("userId").longValue()).isEqualTo(metadata.userId());

    assertThat(json.path("familyId").stringValue()).isEqualTo(metadata.familyId().toString());

    assertThat(json.path("issuedAt").stringValue()).isEqualTo(metadata.issuedAt().toString());

    assertThat(json.path("expiresAt").stringValue()).isEqualTo(metadata.expiresAt().toString());
  }

  @Test
  @DisplayName("既存KeyのMetadataを上書きしない")
  void doesNotOverwriteExistingToken() {

    repository.save(tokenHash, metadata);

    RefreshTokenMetadata differentMetadata =
        new RefreshTokenMetadata(2L, UUID.randomUUID(), metadata.issuedAt(), metadata.expiresAt());

    assertThat(repository.save(tokenHash, differentMetadata)).isFalse();

    assertThat(repository.find(tokenHash)).contains(metadata);
  }

  @Test
  @DisplayName("重複保存によってTTLを延長しない")
  void doesNotExtendTtlOnDuplicateSave() {

    repository.save(tokenHash, metadata);

    redisTemplate.expire(redisKey, Duration.ofSeconds(30));

    assertThat(repository.save(tokenHash, metadata)).isFalse();

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(30000L);
  }

  @Test
  @DisplayName("Metadata取得によってTTLを延長しない")
  void doesNotExtendTtlOnLookup() {

    repository.save(tokenHash, metadata);

    redisTemplate.expire(redisKey, Duration.ofSeconds(30));

    assertThat(repository.find(tokenHash)).contains(metadata);

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(30000L);
  }

  @Test
  @DisplayName("存在しないTokenを取得できない")
  void returnsEmptyForMissingToken() {

    assertThat(repository.find(tokenHash)).isEmpty();
  }

  @Test
  @DisplayName("TTL満了後はTokenを取得できない")
  void returnsEmptyAfterExpiration() {

    repository.save(tokenHash, metadata);

    redisTemplate.expire(redisKey, Duration.ofMillis(100));

    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () -> {
          while (Boolean.TRUE.equals(redisTemplate.hasKey(redisKey))) {

            Thread.sleep(20);
          }
        });

    assertThat(repository.find(tokenHash)).isEmpty();
  }

  @Test
  @DisplayName("Tokenを削除した後は取得できない")
  void deletesToken() {

    repository.save(tokenHash, metadata);

    assertThat(repository.delete(tokenHash)).isTrue();

    assertThat(repository.find(tokenHash)).isEmpty();

    assertThat(redisTemplate.hasKey(redisKey)).isFalse();
  }

  @Test
  @DisplayName("存在しないTokenの削除結果はfalseとなる")
  void returnsFalseForMissingDeletion() {

    assertThat(repository.delete(tokenHash)).isFalse();
  }

  @Test
  @DisplayName("TTLが設定されていないTokenを拒否する")
  void rejectsTokenWithoutTtl() {

    repository.save(tokenHash, metadata);

    redisTemplate.persist(redisKey);

    assertThat(redisTemplate.getExpire(redisKey)).isEqualTo(-1L);

    assertThatThrownBy(() -> repository.find(tokenHash)).isInstanceOf(DataAccessException.class);
  }

  @Test
  @DisplayName("不正なJSONデータを拒否する")
  void rejectsMalformedJson() {

    redisTemplate.opsForValue().set(redisKey, "invalid-json", TTL);

    assertThatThrownBy(() -> repository.find(tokenHash))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid refresh token metadata.")
        .hasNoCause();
  }

  @Test
  @DisplayName("不正なRedisデータ型を拒否する")
  void rejectsWrongRedisDataType() {

    redisTemplate.opsForList().rightPush(redisKey, "invalid-value");

    redisTemplate.expire(redisKey, TTL);

    assertThatThrownBy(() -> repository.find(tokenHash)).isInstanceOf(DataAccessException.class);
  }
}
