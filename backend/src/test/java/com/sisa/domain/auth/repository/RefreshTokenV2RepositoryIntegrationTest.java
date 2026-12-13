package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.token.RefreshTokenFamilyMetadata;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.VerifiedRefreshToken;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("Refresh Token v2 Repository Redis統合テスト")
class RefreshTokenV2RepositoryIntegrationTest {

  private static final int PORT = 6379;
  private static GenericContainer<?> redis;
  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate template;
  private static RefreshTokenV2Repository repository;

  private final List<String> cleanupKeys = new ArrayList<>();
  private UUID id;
  private String rawToken;
  private String hash;
  private String tokenKey;
  private String familyKey;
  private Instant start;
  private Instant end;

  @BeforeAll
  static void startRedis() {
    redis =
        new GenericContainer<>(DockerImageName.parse("redis:8.4.9-alpine"))
            .withExposedPorts(PORT)
            .waitingFor(Wait.forListeningPort())
            .withStartupTimeout(Duration.ofSeconds(60));
    redis.start();
    connectionFactory = new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(PORT));
    connectionFactory.afterPropertiesSet();
    template = new StringRedisTemplate(connectionFactory);
    repository = new RefreshTokenV2Repository(template);
  }

  @BeforeEach
  void setUp() {
    id = UUID.randomUUID();
    rawToken = new RefreshTokenGenerator(new SecureRandom()).generate();
    hash = new RefreshTokenHasher().hash(rawToken);
    tokenKey = RefreshTokenV2Codec.tokenKey(hash);
    familyKey = RefreshTokenV2Codec.familyKey(id);
    cleanupKeys.add(tokenKey);
    cleanupKeys.add(familyKey);
    start = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    end = start.plusSeconds(60);
  }

  @AfterEach
  void cleanUp() {
    template.delete(cleanupKeys);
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
  @DisplayName("TokenとFamilyを発行して同じ絶対有効期限を設定する")
  void issuesAndFindsToken() {
    issue();
    assertThat(repository.findActive(hash, start))
        .contains(new VerifiedRefreshToken(1L, id, start, end));
    assertThat(template.getExpire(tokenKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(60000L);
    assertThat(template.getExpire(familyKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(60000L);
  }

  @Test
  @DisplayName("最大Long会員IDを実Redisで保持する")
  void retainsMaximumUserId() {
    RefreshTokenFamilyMetadata family =
        new RefreshTokenFamilyMetadata(
            Long.MAX_VALUE, id, RefreshTokenFamilyStatus.ACTIVE, hash, start, end);
    assertThat(repository.saveInitial(family, token(id, RefreshTokenState.ACTIVE)))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);
    assertThat(repository.findActive(hash, start))
        .contains(new VerifiedRefreshToken(Long.MAX_VALUE, id, start, end));
  }

  @Test
  @DisplayName("Token原文を保存しない")
  void doesNotStoreRawToken() {
    issue();
    assertThat(tokenKey).doesNotContain(rawToken);
    assertThat(template.opsForValue().get(tokenKey)).isNotNull().doesNotContain(rawToken);
    assertThat(template.opsForValue().get(familyKey)).isNotNull().doesNotContain(rawToken);
  }

  @Test
  @DisplayName("Token Hash衝突時は既存Familyを変更しない")
  void rejectsTokenCollision() {
    issue();
    UUID other = UUID.randomUUID();
    String otherKey = RefreshTokenV2Codec.familyKey(other);
    cleanupKeys.add(otherKey);
    assertThat(
            repository.saveInitial(
                family(other, hash, RefreshTokenFamilyStatus.ACTIVE),
                token(other, RefreshTokenState.ACTIVE)))
        .isEqualTo(RefreshTokenInitialSaveStatus.TOKEN_COLLISION);
    assertThat(template.hasKey(otherKey)).isFalse();
    assertThat(repository.findActive(hash, start))
        .contains(new VerifiedRefreshToken(1L, id, start, end));
  }

  @Test
  @DisplayName("Family ID衝突時は新規Tokenを保存しない")
  void rejectsFamilyCollision() {
    issue();
    String otherHash =
        new RefreshTokenHasher().hash(new RefreshTokenGenerator(new SecureRandom()).generate());
    String otherKey = RefreshTokenV2Codec.tokenKey(otherHash);
    cleanupKeys.add(otherKey);
    assertThat(
            repository.saveInitial(
                family(id, otherHash, RefreshTokenFamilyStatus.ACTIVE),
                token(id, RefreshTokenState.ACTIVE)))
        .isEqualTo(RefreshTokenInitialSaveStatus.FAMILY_COLLISION);
    assertThat(template.hasKey(otherKey)).isFalse();
    assertThat(repository.findActive(hash, start)).isPresent();
  }

  @Test
  @DisplayName("期限切れの初回発行ではRedisデータを作成しない")
  void rejectsExpiredIssue() {
    start = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(120);
    end = start.plusSeconds(60);
    assertThat(
            repository.saveInitial(
                family(id, hash, RefreshTokenFamilyStatus.ACTIVE),
                token(id, RefreshTokenState.ACTIVE)))
        .isEqualTo(RefreshTokenInitialSaveStatus.EXPIRED);
    assertThat(template.hasKey(tokenKey)).isFalse();
    assertThat(template.hasKey(familyKey)).isFalse();
  }

  @Test
  @DisplayName("取得によってTTLを延長しない")
  void doesNotExtendTtl() {
    issue();
    Long before = template.getExpire(tokenKey, TimeUnit.MILLISECONDS);
    assertThat(repository.findActive(hash, start)).isPresent();
    assertThat(template.getExpire(tokenKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(before);
  }

  @Test
  @DisplayName("絶対有効期限に達したTokenは拒否する")
  void rejectsExpiredToken() {
    issue();
    assertThat(repository.findActive(hash, end)).isEmpty();
  }

  @Test
  @DisplayName("v1 Tokenをv2認証に使用しない")
  void ignoresLegacyToken() {
    String v1 = "auth:refresh-token:v1:" + hash;
    cleanupKeys.add(v1);
    template.opsForValue().set(v1, "legacy", Duration.ofMinutes(1));
    assertThat(repository.findActive(hash, start)).isEmpty();
  }

  @Test
  @DisplayName("Familyが存在しない部分状態を拒否する")
  void rejectsMissingFamily() {
    issue();
    template.delete(familyKey);
    assertThatThrownBy(() -> repository.findActive(hash, start))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  @DisplayName("TTLのないTokenを拒否する")
  void rejectsMissingTtl() {
    issue();
    template.persist(tokenKey);
    assertThatThrownBy(() -> repository.findActive(hash, start))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  @DisplayName("Redisの有効期限とMetadataの不一致を拒否する")
  void rejectsTtlMismatch() {
    issue();
    template.expire(familyKey, Duration.ofSeconds(30));
    assertThatThrownBy(() -> repository.findActive(hash, start))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("不正なRedisデータ型を拒否する")
  void rejectsWrongType() {
    issue();
    template.delete(familyKey);
    template.opsForList().rightPush(familyKey, "invalid");
    template.expire(familyKey, Duration.ofMinutes(1));
    assertThatThrownBy(() -> repository.findActive(hash, start))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  @DisplayName("失効状態のFamilyを有効と判定しない")
  void rejectsRevokedFamily() {
    issue();
    DefaultRedisScript<String> replace = new DefaultRedisScript<>();
    replace.setScriptText("redis.call('SET', KEYS[1], ARGV[1], 'KEEPTTL'); return 'OK'");
    replace.setResultType(String.class);
    template.execute(
        replace,
        List.of(familyKey),
        RefreshTokenV2Codec.encodeFamily(family(id, hash, RefreshTokenFamilyStatus.REVOKED)));
    assertThat(repository.findActive(hash, start)).isEmpty();
  }

  @Test
  @DisplayName("不正なLua発行引数ではデータを作成しない")
  void rejectsMalformedIssueArguments() {
    DefaultRedisScript<String> script = new DefaultRedisScript<>();
    script.setLocation(
        new org.springframework.core.io.ClassPathResource("redis/issue-refresh-token-v2.lua"));
    script.setResultType(String.class);
    assertThatThrownBy(
            () ->
                template.execute(
                    script,
                    List.of(tokenKey, familyKey),
                    "invalid",
                    "invalid",
                    Long.toString(end.toEpochMilli())))
        .isInstanceOf(DataAccessException.class);
    assertThat(template.hasKey(tokenKey)).isFalse();
    assertThat(template.hasKey(familyKey)).isFalse();
  }

  private void issue() {
    assertThat(
            repository.saveInitial(
                family(id, hash, RefreshTokenFamilyStatus.ACTIVE),
                token(id, RefreshTokenState.ACTIVE)))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);
  }

  private RefreshTokenFamilyMetadata family(
      UUID familyId, String currentHash, RefreshTokenFamilyStatus status) {
    return new RefreshTokenFamilyMetadata(1L, familyId, status, currentHash, start, end);
  }

  private RefreshTokenRecord token(UUID familyId, RefreshTokenState state) {
    return new RefreshTokenRecord(familyId, state, start, end);
  }
}
