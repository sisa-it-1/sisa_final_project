package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sisa.domain.auth.config.JwtConfig;
import com.sisa.domain.auth.config.RefreshTokenConfig;
import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenRepository;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenMetadata;
import com.sisa.domain.auth.token.VerifiedRefreshToken;
import com.sisa.global.error.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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
      RefreshTokenRepository.class,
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

  private static final String KEY_PREFIX = "auth:refresh-token:v1:";

  private static final Long USER_ID = 1L;

  private static final Duration TTL = Duration.ofDays(7);

  private final Set<String> createdKeys = ConcurrentHashMap.newKeySet();

  @Autowired private ApplicationContext applicationContext;

  @Autowired private RefreshTokenProperties properties;

  @Autowired private RefreshTokenGenerator generator;

  @Autowired private RefreshTokenHasher hasher;

  @Autowired private RefreshTokenRepository repository;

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

    assertThat(RefreshTokenGenerator.isValidToken(issued.tokenValue())).isTrue();

    assertThat(issued.expiresInSeconds()).isEqualTo(TTL.toSeconds());

    assertThat(redisTemplate.hasKey(key)).isTrue();

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(TTL.toMillis());

    String storedValue = redisTemplate.opsForValue().get(key);

    assertThat(key).doesNotContain(issued.tokenValue());

    assertThat(storedValue).isNotNull().doesNotContain(issued.tokenValue());

    VerifiedRefreshToken verified = service.verifyRefreshToken(issued.tokenValue());

    assertThat(verified.userId()).isEqualTo(USER_ID.longValue());

    assertThat(verified.familyId()).isEqualTo(issued.familyId());

    assertThat(verified.issuedAt()).isEqualTo(issued.issuedAt());

    assertThat(verified.expiresAt()).isEqualTo(issued.expiresAt());

    assertThat(service.revokeRefreshToken(issued.tokenValue())).isTrue();

    assertThat(redisTemplate.hasKey(key)).isFalse();

    assertFailure(
        () -> service.verifyRefreshToken(issued.tokenValue()), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(service.revokeRefreshToken(issued.tokenValue())).isFalse();
  }

  @Test
  @DisplayName("Token検証によってRedis TTLを延長しない")
  void doesNotExtendTtlDuringVerification() {

    IssuedRefreshToken issued = issue(USER_ID);

    String key = keyOf(issued.tokenValue());

    redisTemplate.expire(key, Duration.ofSeconds(30));

    Long ttlBefore = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);

    service.verifyRefreshToken(issued.tokenValue());

    Long ttlAfter = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);

    assertThat(ttlBefore).isPositive();

    assertThat(ttlAfter).isPositive().isLessThanOrEqualTo(ttlBefore);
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

    VerifiedRefreshToken verified = service.verifyRefreshToken(second.tokenValue());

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
  @ValueSource(strings = {"NO_TTL", "INVALID_JSON", "WRONG_TYPE"})
  @DisplayName("不正なRedisデータを認証成功として扱わない")
  void rejectsCorruptedRedisData(String corruption) {

    IssuedRefreshToken issued = issue(USER_ID);

    String key = keyOf(issued.tokenValue());

    switch (corruption) {
      case "NO_TTL" -> redisTemplate.persist(key);

      case "INVALID_JSON" ->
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

      VerifiedRefreshToken verified = service.verifyRefreshToken(issued.tokenValue());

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

    Instant issuedAt = clock.instant();

    RefreshTokenMetadata metadata =
        new RefreshTokenMetadata(USER_ID, UUID.randomUUID(), issuedAt, issuedAt.plus(TTL));

    List<Boolean> results = runConcurrently(32, () -> repository.save(tokenHash, metadata));

    assertThat(results).filteredOn(Boolean.TRUE::equals).hasSize(1);

    assertThat(results).filteredOn(Boolean.FALSE::equals).hasSize(31);

    assertThat(repository.find(tokenHash)).contains(metadata);

    assertThat(redisTemplate.getExpire(redisKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(TTL.toMillis());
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

      RefreshTokenRepository unavailableRepository =
          new RefreshTokenRepository(unavailableTemplate);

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
          () -> unavailableService.revokeRefreshToken(token),
          AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

    } finally {

      unavailableFactory.destroy();
    }
  }

  private IssuedRefreshToken issue(Long userId) {

    IssuedRefreshToken issued = service.issueRefreshToken(userId);

    createdKeys.add(keyOf(issued.tokenValue()));

    return issued;
  }

  private String keyOf(String token) {

    return KEY_PREFIX + hasher.hash(token);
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
}
