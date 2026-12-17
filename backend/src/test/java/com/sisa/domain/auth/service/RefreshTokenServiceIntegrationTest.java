package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sisa.domain.auth.config.JwtConfig;
import com.sisa.domain.auth.config.RefreshTokenConfig;
import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenInitialSaveStatus;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@SpringJUnitConfig(
    classes = {
      JwtConfig.class,
      RefreshTokenConfig.class,
      RefreshTokenGenerator.class,
      RefreshTokenHasher.class,
      RefreshTokenV3Repository.class,
      RefreshTokenService.class,
      RefreshTokenServiceIntegrationTest.RedisTestConfig.class
    })
@TestPropertySource(
    properties = {
      "app.auth.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
      "app.auth.jwt.issuer=tsunagu-work-test",
      "app.auth.jwt.audience=tsunagu-work-api-test",
      "app.auth.jwt.access-token-ttl=15m",
      "app.auth.jwt.clock-skew=30s",
      "app.auth.refresh-token.ttl=7d"
    })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("Refresh TokenサービスRedis統合テスト")
class RefreshTokenServiceIntegrationTest {

  private static final String REDIS_IMAGE = "redis:8.4.9-alpine";

  private static final int REDIS_PORT = 6379;

  private static final String KEY_PREFIX = "auth:refresh-token:v3:";

  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";

  private static final Long USER_ID = 1L;

  private static final Duration TTL = Duration.ofDays(7);

  private final Set<String> createdKeys = ConcurrentHashMap.newKeySet();

  @Autowired private ApplicationContext applicationContext;

  @Autowired private RefreshTokenProperties properties;

  @Autowired private RefreshTokenGenerator generator;

  @Autowired private RefreshTokenHasher hasher;

  @Autowired private RefreshTokenV3Repository repository;

  @Autowired private RefreshTokenService service;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired
  @Qualifier("jwtClock") private Clock clock;

  @AfterEach
  void cleanUp() {

    if (!createdKeys.isEmpty()) {

      redisTemplate.delete(createdKeys);

      createdKeys.clear();
    }
  }

  @Test
  @DisplayName("Spring Beanを利用してTokenを発行・検証・失効する")
  void completesRefreshTokenLifecycle() {

    assertThat(applicationContext.getBean(RefreshTokenService.class)).isSameAs(service);

    assertThat(properties.ttl()).isEqualTo(TTL);

    assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);

    IssuedRefreshToken issued = issue(USER_ID);

    String key = keyOf(issued.tokenValue());

    String familyKey = familyKey(issued.familyId());

    assertThat(RefreshTokenGenerator.isValidToken(issued.tokenValue())).isTrue();

    assertThat(issued.expiresInSeconds()).isEqualTo(TTL.toSeconds());

    assertThat(issued.expiresAt()).isEqualTo(issued.issuedAt().plus(TTL));

    assertThat(redisTemplate.hasKey(key)).isTrue();

    assertThat(redisTemplate.hasKey(familyKey)).isTrue();

    assertAbsoluteExpiration(key, issued.expiresAt());

    assertAbsoluteExpiration(familyKey, issued.expiresAt());

    String storedValue = redisTemplate.opsForValue().get(key);

    String storedFamily = redisTemplate.opsForValue().get(familyKey);

    assertThat(key).doesNotContain(issued.tokenValue());

    assertThat(storedValue).isNotNull().doesNotContain(issued.tokenValue());

    assertThat(storedFamily).isNotNull().doesNotContain(issued.tokenValue()).contains("|ACTIVE|");

    VerifiedRefreshTokenV3 verified = service.verifyRefreshToken(issued.tokenValue());

    assertThat(verified.userId()).isEqualTo(USER_ID.longValue());

    assertThat(verified.familyId()).isEqualTo(issued.familyId());

    assertThat(verified.issuedAt()).isEqualTo(issued.issuedAt());

    assertThat(verified.expiresAt()).isEqualTo(issued.expiresAt());

    assertThat(verified.tenantContext()).isEqualTo(TenantContext.account());

    assertThat(service.revokeRefreshToken(issued.tokenValue())).isTrue();

    assertThat(redisTemplate.hasKey(key)).isTrue();

    assertThat(redisTemplate.opsForValue().get(familyKey)).contains("|REVOKED|");

    assertAbsoluteExpiration(key, issued.expiresAt());

    assertAbsoluteExpiration(familyKey, issued.expiresAt());

    assertFailure(
        () -> service.verifyRefreshToken(issued.tokenValue()), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(service.revokeRefreshToken(issued.tokenValue())).isFalse();
  }

  @Test
  @DisplayName("Token検証によってRedis TTLを延長しない")
  void doesNotExtendTtlDuringVerification() {

    IssuedRefreshToken issued = issue(USER_ID);

    String key = keyOf(issued.tokenValue());

    String familyKey = familyKey(issued.familyId());

    long expirationBefore = readAbsoluteExpiration(key);

    long familyExpirationBefore = readAbsoluteExpiration(familyKey);

    assertThat(expirationBefore).isEqualTo(issued.expiresAt().toEpochMilli());

    assertThat(familyExpirationBefore).isEqualTo(issued.expiresAt().toEpochMilli());

    service.verifyRefreshToken(issued.tokenValue());

    assertThat(readAbsoluteExpiration(key)).isEqualTo(expirationBefore);

    assertThat(readAbsoluteExpiration(familyKey)).isEqualTo(familyExpirationBefore);

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();

    assertThat(redisTemplate.getExpire(familyKey, TimeUnit.MILLISECONDS)).isPositive();
  }

  @Test
  @DisplayName("Redis TTL満了後はTokenを検証できない")
  void rejectsExpiredRedisKey() {

    IssuedRefreshToken issued = issue(USER_ID);

    String key = keyOf(issued.tokenValue());

    redisTemplate.expire(key, Duration.ofMillis(100));

    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () -> {
          while (Boolean.TRUE.equals(redisTemplate.hasKey(key))) {

            Thread.sleep(20);
          }
        });

    assertFailure(
        () -> service.verifyRefreshToken(issued.tokenValue()), AuthErrorCode.REFRESH_TOKEN_INVALID);
  }

  @Test
  @DisplayName("Redis TTLが残っていてもMetadataの有効期限を検証する")
  void rejectsExpiredMetadata() {

    IssuedRefreshToken issued = issue(USER_ID);

    String key = keyOf(issued.tokenValue());

    assertThat(redisTemplate.getExpire(key)).isPositive();

    RefreshTokenService expiredService =
        createService(Clock.fixed(issued.expiresAt(), ZoneOffset.UTC));

    assertFailure(
        () -> expiredService.verifyRefreshToken(issued.tokenValue()),
        AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(redisTemplate.hasKey(key)).isTrue();
  }

  @Test
  @DisplayName("現在より未来に発行されたTokenを拒否する")
  void rejectsFutureIssuedToken() {

    IssuedRefreshToken issued = issue(USER_ID);

    RefreshTokenService earlierService =
        createService(Clock.fixed(issued.issuedAt().minusMillis(1), ZoneOffset.UTC));

    assertFailure(
        () -> earlierService.verifyRefreshToken(issued.tokenValue()),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
  }

  @Test
  @DisplayName("同一会員の複数セッションを独立して管理する")
  void isolatesMultipleSessions() {

    IssuedRefreshToken first = issue(USER_ID);

    IssuedRefreshToken second = issue(USER_ID);

    assertThat(first.tokenValue()).isNotEqualTo(second.tokenValue());

    assertThat(first.familyId()).isNotEqualTo(second.familyId());

    assertThat(service.revokeRefreshToken(first.tokenValue())).isTrue();

    assertFailure(
        () -> service.verifyRefreshToken(first.tokenValue()), AuthErrorCode.REFRESH_TOKEN_INVALID);

    VerifiedRefreshTokenV3 verified = service.verifyRefreshToken(second.tokenValue());

    assertThat(verified.userId()).isEqualTo(USER_ID.longValue());

    assertThat(verified.familyId()).isEqualTo(second.familyId());
  }

  @Test
  @DisplayName("未発行のTokenを拒否する")
  void rejectsUnknownToken() {

    String token = generator.generate();

    assertFailure(() -> service.verifyRefreshToken(token), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(service.revokeRefreshToken(token)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"NO_TTL", "INVALID_RECORD", "WRONG_TYPE"})
  @DisplayName("不正なRedisデータを認証成功として扱わない")
  void rejectsCorruptedRedisData(String corruption) {

    IssuedRefreshToken issued = issue(USER_ID);

    String key = keyOf(issued.tokenValue());

    switch (corruption) {
      case "NO_TTL" -> redisTemplate.persist(key);

      case "INVALID_RECORD" ->
          redisTemplate
              .opsForValue()
              .set(key, "invalid-refresh-token-metadata", Duration.ofMinutes(1));

      case "WRONG_TYPE" -> {
        redisTemplate.delete(key);

        redisTemplate.opsForList().rightPush(key, "invalid-value");

        redisTemplate.expire(key, Duration.ofMinutes(1));
      }

      default -> throw new IllegalArgumentException("Unsupported corruption type.");
    }

    assertFailure(
        () -> service.verifyRefreshToken(issued.tokenValue()),
        AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);
  }

  @Test
  @DisplayName("同時発行時にもTokenとFamily IDが重複しない")
  void issuesIndependentTokensConcurrently() throws Exception {

    int requestCount = 32;

    List<IssuedRefreshToken> issuedTokens = runConcurrently(requestCount, () -> issue(USER_ID));

    assertThat(issuedTokens).hasSize(requestCount);

    assertThat(issuedTokens).extracting(IssuedRefreshToken::tokenValue).doesNotHaveDuplicates();

    assertThat(issuedTokens).extracting(IssuedRefreshToken::familyId).doesNotHaveDuplicates();

    for (IssuedRefreshToken issued : issuedTokens) {

      VerifiedRefreshTokenV3 verified = service.verifyRefreshToken(issued.tokenValue());

      assertThat(verified.userId()).isEqualTo(USER_ID.longValue());

      assertThat(verified.familyId()).isEqualTo(issued.familyId());
    }
  }

  @Test
  @DisplayName("同一Hashの同時保存では1件のみ成功する")
  void savesExactlyOneTokenOnConcurrentCollision() throws Exception {

    String tokenHash = hasher.hash(generator.generate());

    String redisKey = KEY_PREFIX + tokenHash;

    createdKeys.add(redisKey);

    Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);

    Instant expiresAt = issuedAt.plus(TTL);

    UUID familyId = UUID.randomUUID();

    String redisFamilyKey = familyKey(familyId);

    createdKeys.add(redisFamilyKey);

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            USER_ID,
            familyId,
            RefreshTokenFamilyStatus.ACTIVE,
            tokenHash,
            issuedAt,
            expiresAt,
            TenantContext.account());

    RefreshTokenRecord token =
        new RefreshTokenRecord(familyId, RefreshTokenState.ACTIVE, issuedAt, expiresAt);

    List<RefreshTokenInitialSaveStatus> results =
        runConcurrently(32, () -> repository.saveInitial(family, token));

    assertThat(results).filteredOn(RefreshTokenInitialSaveStatus.SAVED::equals).hasSize(1);

    assertThat(results)
        .filteredOn(RefreshTokenInitialSaveStatus.TOKEN_COLLISION::equals)
        .hasSize(31);

    assertThat(repository.findActive(tokenHash, clock.instant()))
        .contains(
            new VerifiedRefreshTokenV3(
                USER_ID, familyId, issuedAt, expiresAt, TenantContext.account()));

    assertAbsoluteExpiration(redisKey, expiresAt);

    assertAbsoluteExpiration(redisFamilyKey, expiresAt);
  }

  @Test
  @DisplayName("実Redis停止後はToken操作をFail Closedとする")
  void failsClosedWhenRedisIsUnavailable() {

    String host;

    int port;

    try (GenericContainer<?> isolatedRedis = createRedisContainer()) {

      isolatedRedis.start();

      host = isolatedRedis.getHost();

      port = isolatedRedis.getMappedPort(REDIS_PORT);

      isolatedRedis.stop();
    }

    RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(host, port);

    LettuceClientConfiguration clientConfiguration =
        LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(2)).build();

    LettuceConnectionFactory unavailableFactory =
        new LettuceConnectionFactory(configuration, clientConfiguration);

    try {

      unavailableFactory.afterPropertiesSet();

      StringRedisTemplate unavailableTemplate = new StringRedisTemplate(unavailableFactory);

      RefreshTokenV3Repository unavailableRepository =
          new RefreshTokenV3Repository(unavailableTemplate);

      RefreshTokenService unavailableService =
          new RefreshTokenService(properties, generator, hasher, unavailableRepository, clock);

      String token = generator.generate();

      assertFailure(
          () -> unavailableService.issueRefreshToken(USER_ID),
          AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

      assertFailure(
          () -> unavailableService.verifyRefreshToken(token),
          AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

      assertFailure(
          () -> unavailableService.rotateRefreshToken(token),
          AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

      assertFailure(
          () -> unavailableService.revokeRefreshToken(token),
          AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

    } finally {

      unavailableFactory.destroy();
    }
  }

  @Test
  @DisplayName("実Redisで会員IDを保持するRotationとReuse Detectionを実行する")
  void rotatesAndDetectsReuse() {

    IssuedRefreshToken initial = issue(USER_ID);

    IssuedRefreshToken independent = issue(USER_ID);

    RotatedRefreshToken rotationResult = service.rotateRefreshToken(initial.tokenValue());

    IssuedRefreshToken rotated = rotationResult.refreshToken();

    createdKeys.add(keyOf(rotated.tokenValue()));

    assertThat(rotationResult.userId()).isEqualTo(USER_ID.longValue());

    assertThat(rotated.tokenValue()).isNotEqualTo(initial.tokenValue());

    assertThat(rotated.familyId()).isEqualTo(initial.familyId());

    assertThat(rotated.expiresAt()).isEqualTo(initial.expiresAt());

    VerifiedRefreshTokenV3 verified = service.verifyRefreshToken(rotated.tokenValue());

    assertThat(verified.userId()).isEqualTo(rotationResult.userId());

    assertThat(verified.familyId()).isEqualTo(initial.familyId());

    assertThat(verified.issuedAt()).isEqualTo(rotated.issuedAt());

    assertThat(verified.expiresAt()).isEqualTo(rotated.expiresAt());

    assertFailure(
        () -> service.verifyRefreshToken(initial.tokenValue()),
        AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(service.verifyRefreshToken(rotated.tokenValue()).familyId())
        .isEqualTo(initial.familyId());

    assertFailure(
        () -> service.rotateRefreshToken(initial.tokenValue()),
        AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(redisTemplate.opsForValue().get(familyKey(initial.familyId())))
        .contains("|REVOKED|");

    assertFailure(
        () -> service.verifyRefreshToken(rotated.tokenValue()),
        AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(service.verifyRefreshToken(independent.tokenValue()).familyId())
        .isEqualTo(independent.familyId());
  }

  @Test
  @DisplayName("旧v1 Tokenをv3サービスで使用できない")
  void rejectsLegacyToken() {

    String token = generator.generate();

    String legacyKey = "auth:refresh-token:v1:" + hasher.hash(token);

    createdKeys.add(legacyKey);

    redisTemplate.opsForValue().set(legacyKey, "legacy", Duration.ofMinutes(1));

    assertFailure(() -> service.verifyRefreshToken(token), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertFailure(() -> service.rotateRefreshToken(token), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(service.revokeRefreshToken(token)).isFalse();

    assertThat(redisTemplate.opsForValue().get(legacyKey)).isEqualTo("legacy");
  }

  private long readAbsoluteExpiration(String key) {

    DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    script.setScriptText("return redis.call('PEXPIRETIME', KEYS[1])");

    script.setResultType(Long.class);

    Long expiration = redisTemplate.execute(script, List.of(key));

    assertThat(expiration).isNotNull().isPositive();

    return expiration;
  }

  private void assertAbsoluteExpiration(String key, Instant expectedExpiration) {

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();

    assertThat(readAbsoluteExpiration(key)).isEqualTo(expectedExpiration.toEpochMilli());
  }

  private IssuedRefreshToken issue(Long userId) {

    IssuedRefreshToken issued = service.issueRefreshToken(userId);

    createdKeys.add(keyOf(issued.tokenValue()));

    createdKeys.add(familyKey(issued.familyId()));

    return issued;
  }

  private String keyOf(String token) {

    return KEY_PREFIX + hasher.hash(token);
  }

  private static String familyKey(UUID familyId) {

    return FAMILY_PREFIX + familyId;
  }

  private RefreshTokenService createService(Clock testClock) {

    return new RefreshTokenService(properties, generator, hasher, repository, testClock);
  }

  private static void assertFailure(ThrowingCallable action, AuthErrorCode expectedErrorCode) {

    assertThatThrownBy(action)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

              assertThat(exception.getMessage()).isEqualTo(expectedErrorCode.getMessage());

              assertThat(exception.getCause()).isNull();
            });
  }

  private static <T> List<T> runConcurrently(int taskCount, Callable<T> task) throws Exception {

    CountDownLatch readyLatch = new CountDownLatch(taskCount);

    CountDownLatch startLatch = new CountDownLatch(1);

    List<Future<T>> futures = new ArrayList<>();

    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {

      try {

        for (int index = 0; index < taskCount; index++) {

          Future<T> future =
              executor.submit(
                  () -> {
                    readyLatch.countDown();

                    if (!startLatch.await(15, TimeUnit.SECONDS)) {

                      throw new IllegalStateException("Concurrent task start timed out.");
                    }

                    return task.call();
                  });

          futures.add(future);
        }

        assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();

        startLatch.countDown();

        List<T> results = new ArrayList<>();

        for (Future<T> future : futures) {

          results.add(future.get(15, TimeUnit.SECONDS));
        }

        return results;

      } finally {

        startLatch.countDown();

        futures.forEach(future -> future.cancel(true));
      }
    }
  }

  private static GenericContainer<?> createRedisContainer() {

    return new GenericContainer<>(DockerImageName.parse(REDIS_IMAGE))
        .withExposedPorts(REDIS_PORT)
        .waitingFor(Wait.forListeningPort())
        .withStartupTimeout(Duration.ofSeconds(60));
  }

  @Configuration(proxyBeanMethods = false)
  static class RedisTestConfig {

    @Bean(destroyMethod = "stop")
    GenericContainer<?> refreshTokenRedis() {

      GenericContainer<?> container = createRedisContainer();

      container.start();

      return container;
    }

    @Bean
    LettuceConnectionFactory redisConnectionFactory(GenericContainer<?> refreshTokenRedis) {

      return new LettuceConnectionFactory(
          refreshTokenRedis.getHost(), refreshTokenRedis.getMappedPort(REDIS_PORT));
    }

    @Bean
    StringRedisTemplate stringRedisTemplate(LettuceConnectionFactory connectionFactory) {

      return new StringRedisTemplate(connectionFactory);
    }
  }

  @Test
  @DisplayName("TENANT ScopeをServiceのRotation後も維持する")
  void preservesTenantContextDuringRotation() {

    String tokenValue = generator.generate();
    String tokenHash = hasher.hash(tokenValue);

    UUID familyId = UUID.randomUUID();

    Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);

    Instant expiresAt = issuedAt.plusSeconds(60);

    TenantContext context = TenantContext.tenant(Long.MAX_VALUE);

    createdKeys.add(keyOf(tokenValue));
    createdKeys.add(familyKey(familyId));

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            USER_ID,
            familyId,
            RefreshTokenFamilyStatus.ACTIVE,
            tokenHash,
            issuedAt,
            expiresAt,
            context);

    RefreshTokenRecord record =
        new RefreshTokenRecord(familyId, RefreshTokenState.ACTIVE, issuedAt, expiresAt);

    assertThat(repository.saveInitial(family, record))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);

    assertThat(service.verifyRefreshToken(tokenValue).tenantContext()).isEqualTo(context);

    RotatedRefreshToken rotated = service.rotateRefreshToken(tokenValue);

    createdKeys.add(keyOf(rotated.refreshToken().tokenValue()));

    assertThat(rotated.tenantContext()).isEqualTo(context);

    assertThat(rotated.refreshToken().familyId()).isEqualTo(familyId);

    assertThat(rotated.refreshToken().expiresAt()).isEqualTo(expiresAt);

    assertThat(service.verifyRefreshToken(rotated.refreshToken().tokenValue()).tenantContext())
        .isEqualTo(context);

    assertThat(redisTemplate.opsForValue().get(familyKey(familyId)))
        .endsWith("|TENANT|9223372036854775807");

    assertFailure(
        () -> service.verifyRefreshToken(tokenValue), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertAbsoluteExpiration(familyKey(familyId), expiresAt);
  }

  @Test
  @DisplayName("正常な旧v2セッションでもv3サービスでは使用できない")
  void rejectsValidV2Session() {

    String tokenValue = generator.generate();
    String tokenHash = hasher.hash(tokenValue);

    UUID familyId = UUID.randomUUID();

    Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);

    Instant expiresAt = issuedAt.plusSeconds(60);

    String legacyTokenKey = "auth:refresh-token:v2:" + tokenHash;

    String legacyFamilyKey = "auth:refresh-family:v2:" + familyId;

    createdKeys.add(legacyTokenKey);
    createdKeys.add(legacyFamilyKey);

    var legacyRepository =
        new com.sisa.domain.auth.repository.RefreshTokenV2Repository(redisTemplate);

    var legacyFamily =
        new com.sisa.domain.auth.token.RefreshTokenFamilyMetadata(
            USER_ID, familyId, RefreshTokenFamilyStatus.ACTIVE, tokenHash, issuedAt, expiresAt);

    var tokenRecord =
        new RefreshTokenRecord(familyId, RefreshTokenState.ACTIVE, issuedAt, expiresAt);

    assertThat(legacyRepository.saveInitial(legacyFamily, tokenRecord))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);

    assertThat(legacyRepository.findActive(tokenHash, clock.instant())).isPresent();

    String before = redisTemplate.opsForValue().get(legacyFamilyKey);

    assertFailure(
        () -> service.verifyRefreshToken(tokenValue), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertFailure(
        () -> service.rotateRefreshToken(tokenValue), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(service.revokeRefreshToken(tokenValue)).isFalse();

    assertThat(redisTemplate.opsForValue().get(legacyFamilyKey)).isEqualTo(before);

    assertThat(redisTemplate.hasKey(keyOf(tokenValue))).isFalse();

    assertAbsoluteExpiration(legacyFamilyKey, expiresAt);
  }
}
