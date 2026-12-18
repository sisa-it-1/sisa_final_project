package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenRotationStatus;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.security.TenantContext;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("Refresh Token v3絶対有効期限・異常状態Redis統合テスト")
class RefreshTokenV3RepositoryExpirationIntegrationTest {

  private static final TenantContext CONTEXT = TenantContext.tenant(Long.MAX_VALUE);

  private static final String REDIS_IMAGE = "redis:8.4.9-alpine";

  private static final int REDIS_PORT = 6379;

  private static final long USER_ID = 1L;

  private static final Duration NORMAL_TTL = Duration.ofMinutes(1);

  private static final Duration SHORT_TTL = Duration.ofSeconds(6);

  private static GenericContainer<?> redis;

  private static LettuceConnectionFactory connectionFactory;

  private static StringRedisTemplate template;

  private static RefreshTokenV3Repository repository;

  private final RefreshTokenGenerator generator = new RefreshTokenGenerator(new SecureRandom());

  private final RefreshTokenHasher hasher = new RefreshTokenHasher();

  private final Set<String> cleanupKeys = new HashSet<>();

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

    repository = new RefreshTokenV3Repository(template);
  }

  @AfterEach
  void cleanUp() {

    if (!cleanupKeys.isEmpty()) {

      template.delete(cleanupKeys);

      cleanupKeys.clear();
    }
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

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @Timeout(30)
  @DisplayName("Rotation履歴とFamilyは失効状態にかかわらず同じ絶対有効期限で消滅する")
  void expiresAllRecordsAtOriginalDeadline(boolean revokeBeforeExpiration)
      throws InterruptedException {

    Session session = issueSession(USER_ID, SHORT_TTL);

    String secondHash = newCandidateHash();

    String thirdHash = newCandidateHash();

    Instant secondIssuedAt = currentTime();

    assertThat(repository.rotate(session.tokenHash(), secondHash, secondIssuedAt).status())
        .isEqualTo(RefreshTokenRotationStatus.ROTATED);

    Instant thirdIssuedAt = currentTime();

    assertThat(repository.rotate(secondHash, thirdHash, thirdIssuedAt).status())
        .isEqualTo(RefreshTokenRotationStatus.ROTATED);

    List<String> keys =
        List.of(
            session.tokenKey(),
            session.familyKey(),
            RefreshTokenV3Codec.tokenKey(secondHash),
            RefreshTokenV3Codec.tokenKey(thirdHash));

    assertThat(readToken(session.tokenHash()).state()).isEqualTo(RefreshTokenState.USED);

    assertThat(readToken(secondHash).state()).isEqualTo(RefreshTokenState.USED);

    assertThat(readToken(thirdHash).state()).isEqualTo(RefreshTokenState.ACTIVE);

    assertThat(readFamily(session).currentTokenHash()).isEqualTo(thirdHash);

    assertThat(repository.findActive(thirdHash, currentTime()))
        .contains(
            new VerifiedRefreshTokenV3(
                USER_ID, session.familyId(), thirdIssuedAt, session.expiresAt(), CONTEXT));

    if (revokeBeforeExpiration) {

      assertThat(repository.revokeFamily(session.tokenHash(), currentTime())).isTrue();

      assertThat(readFamily(session).status()).isEqualTo(RefreshTokenFamilyStatus.REVOKED);

      assertThat(repository.findActive(thirdHash, currentTime())).isEmpty();

    } else {

      assertThat(readFamily(session).status()).isEqualTo(RefreshTokenFamilyStatus.ACTIVE);
    }

    for (String key : keys) {

      assertThat(readAbsoluteExpiration(key)).isEqualTo(session.expiresAt().toEpochMilli());
    }

    awaitExpiration(keys);

    for (String key : keys) {

      assertThat(template.hasKey(key)).isFalse();
    }

    assertThat(repository.findActive(session.tokenHash(), currentTime())).isEmpty();

    assertThat(repository.findActive(secondHash, currentTime())).isEmpty();

    assertThat(repository.findActive(thirdHash, currentTime())).isEmpty();

    String candidate = newCandidateHash();

    assertThat(repository.rotate(thirdHash, candidate, currentTime()).status())
        .isEqualTo(RefreshTokenRotationStatus.INVALID);

    assertThat(repository.revokeFamily(thirdHash, currentTime())).isFalse();

    assertThat(template.hasKey(RefreshTokenV3Codec.tokenKey(candidate))).isFalse();

    assertThat(template.hasKey(session.familyKey())).isFalse();
  }

  @Test
  @DisplayName("絶対有効期限の1ミリ秒前と満了時刻を区別する")
  void distinguishesAbsoluteExpirationBoundary() {

    Session session = issueSession(USER_ID, NORMAL_TTL);

    Instant lastValidTime = session.expiresAt().minusMillis(1);

    String nextHash = newCandidateHash();

    assertThat(repository.findActive(session.tokenHash(), lastValidTime)).isPresent();

    RefreshTokenV3RotationResult result =
        repository.rotate(session.tokenHash(), nextHash, lastValidTime);

    assertThat(result.status()).isEqualTo(RefreshTokenRotationStatus.ROTATED);

    assertThat(result.token())
        .contains(
            new VerifiedRefreshTokenV3(
                USER_ID, session.familyId(), lastValidTime, session.expiresAt(), CONTEXT));

    assertThat(repository.findActive(nextHash, lastValidTime)).isPresent();

    assertThat(repository.findActive(nextHash, session.expiresAt())).isEmpty();

    String rejectedCandidate = newCandidateHash();

    assertThat(repository.rotate(nextHash, rejectedCandidate, session.expiresAt()).status())
        .isEqualTo(RefreshTokenRotationStatus.EXPIRED);

    assertThat(
            repository.rotate(session.tokenHash(), rejectedCandidate, session.expiresAt()).status())
        .isEqualTo(RefreshTokenRotationStatus.EXPIRED);

    assertThat(repository.revokeFamily(nextHash, session.expiresAt())).isFalse();

    assertThat(readFamily(session).status()).isEqualTo(RefreshTokenFamilyStatus.ACTIVE);

    assertThat(readFamily(session).currentTokenHash()).isEqualTo(nextHash);

    assertThat(template.hasKey(RefreshTokenV3Codec.tokenKey(rejectedCandidate))).isFalse();

    assertThat(readAbsoluteExpiration(RefreshTokenV3Codec.tokenKey(nextHash)))
        .isEqualTo(session.expiresAt().toEpochMilli());
  }

  @ParameterizedTest
  @EnumSource(FamilyCorruption.class)
  @DisplayName("Familyの異常状態では検証・Rotation・失効を成功として扱わない")
  void rejectsCorruptedFamily(FamilyCorruption corruption) {

    Session session = issueSession(USER_ID, NORMAL_TTL);

    String originalToken = template.opsForValue().get(session.tokenKey());

    assertThat(originalToken).isNotNull();

    switch (corruption) {
      case MISSING_FAMILY -> template.delete(session.familyKey());

      case NO_TTL -> template.persist(session.familyKey());

      case WRONG_TYPE -> {
        template.delete(session.familyKey());

        template.opsForList().rightPush(session.familyKey(), "invalid-family-value");

        template.expire(session.familyKey(), NORMAL_TTL);
      }

      case MALFORMED_RECORD -> replaceKeepingTtl(session.familyKey(), "invalid-family-record");
    }

    String candidate = newCandidateHash();

    Instant now = currentTime();

    assertThatThrownBy(() -> repository.findActive(session.tokenHash(), now))
        .isInstanceOfAny(IllegalStateException.class, DataAccessException.class);

    assertThatThrownBy(() -> repository.rotate(session.tokenHash(), candidate, now))
        .isInstanceOf(DataAccessException.class);

    assertThatThrownBy(() -> repository.revokeFamily(session.tokenHash(), now))
        .isInstanceOf(DataAccessException.class);

    assertThat(template.opsForValue().get(session.tokenKey())).isEqualTo(originalToken);

    assertThat(template.hasKey(RefreshTokenV3Codec.tokenKey(candidate))).isFalse();

    assertThat(readAbsoluteExpiration(session.tokenKey()))
        .isEqualTo(session.expiresAt().toEpochMilli());
  }

  @Test
  @DisplayName("Family更新前の部分書き込み状態では旧Tokenも新Tokenも認証できない")
  void rejectsBothTokensAfterPartialRotation() {

    Session session = issueSession(USER_ID, NORMAL_TTL);

    String orphanHash = newCandidateHash();

    Instant rotationTime = currentTime();

    RefreshTokenRecord usedToken =
        new RefreshTokenRecord(
            session.familyId(), RefreshTokenState.USED, session.issuedAt(), session.expiresAt());

    RefreshTokenRecord orphanToken =
        new RefreshTokenRecord(
            session.familyId(), RefreshTokenState.ACTIVE, rotationTime, session.expiresAt());

    // 旧Tokenの消費までは完了している。
    replaceKeepingTtl(session.tokenKey(), RefreshTokenV3Codec.encodeToken(usedToken));

    // 新Tokenは保存されたが、Familyの現在Hashは更新されていない。
    writeWithAbsoluteExpiration(
        RefreshTokenV3Codec.tokenKey(orphanHash),
        RefreshTokenV3Codec.encodeToken(orphanToken),
        session.expiresAt());

    RefreshTokenV3FamilyMetadata before = readFamily(session);

    assertThat(before.status()).isEqualTo(RefreshTokenFamilyStatus.ACTIVE);

    assertThat(before.currentTokenHash()).isEqualTo(session.tokenHash());

    String candidate = newCandidateHash();

    for (String hash : List.of(session.tokenHash(), orphanHash)) {

      assertThatThrownBy(() -> repository.findActive(hash, rotationTime))
          .isInstanceOf(IllegalStateException.class);

      assertThatThrownBy(() -> repository.rotate(hash, candidate, rotationTime))
          .isInstanceOf(DataAccessException.class);

      assertThatThrownBy(() -> repository.revokeFamily(hash, rotationTime))
          .isInstanceOf(DataAccessException.class);
    }

    assertThat(template.hasKey(RefreshTokenV3Codec.tokenKey(candidate))).isFalse();

    assertThat(readFamily(session)).isEqualTo(before);

    assertThat(readToken(session.tokenHash())).isEqualTo(usedToken);

    assertThat(readToken(orphanHash)).isEqualTo(orphanToken);

    assertThat(readAbsoluteExpiration(session.tokenKey()))
        .isEqualTo(session.expiresAt().toEpochMilli());

    assertThat(readAbsoluteExpiration(session.familyKey()))
        .isEqualTo(session.expiresAt().toEpochMilli());

    assertThat(readAbsoluteExpiration(RefreshTokenV3Codec.tokenKey(orphanHash)))
        .isEqualTo(session.expiresAt().toEpochMilli());
  }

  @Test
  @DisplayName("最大Long会員IDを複数回Rotationしても精度を失わない")
  void preservesMaximumUserIdAcrossRotations() {

    Session session = issueSession(Long.MAX_VALUE, NORMAL_TTL);

    String currentHash = session.tokenHash();

    for (int index = 0; index < 5; index++) {

      String nextHash = newCandidateHash();

      Instant rotationTime = currentTime();

      RefreshTokenV3RotationResult result = repository.rotate(currentHash, nextHash, rotationTime);

      assertThat(result.status()).isEqualTo(RefreshTokenRotationStatus.ROTATED);

      assertThat(result.token())
          .contains(
              new VerifiedRefreshTokenV3(
                  Long.MAX_VALUE, session.familyId(), rotationTime, session.expiresAt(), CONTEXT));

      assertThat(readFamily(session).userId()).isEqualTo(Long.MAX_VALUE);

      assertThat(template.opsForValue().get(session.familyKey()))
          .startsWith("9223372036854775807|");

      assertThat(repository.findActive(currentHash, rotationTime)).isEmpty();

      currentHash = nextHash;
    }

    assertThat(repository.findActive(currentHash, currentTime()))
        .isPresent()
        .get()
        .extracting(VerifiedRefreshTokenV3::userId)
        .isEqualTo(Long.MAX_VALUE);

    assertThat(repository.rotate(session.tokenHash(), newCandidateHash(), currentTime()).status())
        .isEqualTo(RefreshTokenRotationStatus.REUSE_DETECTED);

    assertThat(readFamily(session).status()).isEqualTo(RefreshTokenFamilyStatus.REVOKED);

    assertThat(readFamily(session).userId()).isEqualTo(Long.MAX_VALUE);

    assertThat(repository.findActive(currentHash, currentTime())).isEmpty();
  }

  private Session issueSession(long userId, Duration ttl) {

    UUID familyId = UUID.randomUUID();

    String tokenHash = newCandidateHash();

    Instant issuedAt = currentTime();

    Instant expiresAt = issuedAt.plus(ttl);

    cleanupKeys.add(RefreshTokenV3Codec.familyKey(familyId));

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            userId,
            familyId,
            RefreshTokenFamilyStatus.ACTIVE,
            tokenHash,
            issuedAt,
            expiresAt,
            CONTEXT);

    RefreshTokenRecord token =
        new RefreshTokenRecord(familyId, RefreshTokenState.ACTIVE, issuedAt, expiresAt);

    assertThat(repository.saveInitial(family, token))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);

    return new Session(familyId, tokenHash, issuedAt, expiresAt);
  }

  private String newCandidateHash() {

    String hash = hasher.hash(generator.generate());

    cleanupKeys.add(RefreshTokenV3Codec.tokenKey(hash));

    return hash;
  }

  private static Instant currentTime() {

    return Instant.now().truncatedTo(ChronoUnit.MILLIS);
  }

  private static RefreshTokenRecord readToken(String hash) {

    String value = template.opsForValue().get(RefreshTokenV3Codec.tokenKey(hash));

    assertThat(value).isNotNull();

    return RefreshTokenV3Codec.decodeToken(value);
  }

  private static RefreshTokenV3FamilyMetadata readFamily(Session session) {

    String value = template.opsForValue().get(session.familyKey());

    assertThat(value).isNotNull();

    return RefreshTokenV3Codec.decodeFamily(value);
  }

  private static long readAbsoluteExpiration(String key) {

    DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    script.setScriptText("return redis.call('PEXPIRETIME', KEYS[1])");

    script.setResultType(Long.class);

    Long result = template.execute(script, List.of(key));

    assertThat(result).isNotNull();

    return result;
  }

  private static void replaceKeepingTtl(String key, String value) {

    DefaultRedisScript<String> script = new DefaultRedisScript<>();

    script.setScriptText(
        """
        redis.call(
            'SET', KEYS[1], ARGV[1], 'KEEPTTL')
        return 'OK'
        """);

    script.setResultType(String.class);

    assertThat(template.execute(script, List.of(key), value)).isEqualTo("OK");
  }

  private static void writeWithAbsoluteExpiration(String key, String value, Instant expiresAt) {

    DefaultRedisScript<String> script = new DefaultRedisScript<>();

    script.setScriptText(
        """
        redis.call(
            'SET', KEYS[1], ARGV[1], 'PXAT', ARGV[2])
        return 'OK'
        """);

    script.setResultType(String.class);

    assertThat(
            template.execute(script, List.of(key), value, Long.toString(expiresAt.toEpochMilli())))
        .isEqualTo("OK");
  }

  private static void awaitExpiration(List<String> keys) throws InterruptedException {

    long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();

    while (System.nanoTime() < deadline) {

      boolean allExpired =
          keys.stream().noneMatch(key -> Boolean.TRUE.equals(template.hasKey(key)));

      if (allExpired) {

        return;
      }

      Thread.sleep(20);
    }

    throw new AssertionError("Refresh token family records did not expire.");
  }

  private enum FamilyCorruption {
    MISSING_FAMILY,
    NO_TTL,
    WRONG_TYPE,
    MALFORMED_RECORD
  }

  private record Session(UUID familyId, String tokenHash, Instant issuedAt, Instant expiresAt) {

    String tokenKey() {

      return RefreshTokenV3Codec.tokenKey(tokenHash);
    }

    String familyKey() {

      return RefreshTokenV3Codec.familyKey(familyId);
    }
  }
}
