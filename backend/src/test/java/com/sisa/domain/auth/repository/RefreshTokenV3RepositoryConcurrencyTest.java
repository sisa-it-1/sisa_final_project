package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.service.RefreshTokenService;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenRotationStatus;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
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
import org.junit.jupiter.api.Timeout;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("Refresh Token v3同時実行・競合Redis統合テスト")
class RefreshTokenV3RepositoryConcurrencyTest {

  private static final TenantContext CONTEXT = TenantContext.tenant(Long.MAX_VALUE);

  private static final String REDIS_IMAGE = "redis:8.4.9-alpine";

  private static final int REDIS_PORT = 6379;

  private static final long USER_ID = 1L;

  private static final Duration TTL = Duration.ofMinutes(5);

  private static GenericContainer<?> redis;

  private static LettuceConnectionFactory connectionFactory;

  private static StringRedisTemplate template;

  private static RefreshTokenV3Repository repository;

  private final RefreshTokenGenerator generator = new RefreshTokenGenerator(new SecureRandom());

  private final RefreshTokenHasher hasher = new RefreshTokenHasher();

  private final Set<String> cleanupKeys = ConcurrentHashMap.newKeySet();

  private Instant now;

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

  @BeforeEach
  void setUp() {

    now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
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

  @Test
  @Timeout(60)
  @DisplayName("同一Tokenの32件同時Rotationでは1件のみ成功しFamilyが失効する")
  void detectsReuseDuringConcurrentRotation() throws Exception {

    Session session = issueSession();

    int requestCount = 32;

    List<String> candidates = new ArrayList<>();

    List<Callable<RefreshTokenV3RotationResult>> tasks = new ArrayList<>();

    for (int index = 0; index < requestCount; index++) {

      String candidate = newCandidateHash();

      candidates.add(candidate);

      tasks.add(() -> repository.rotate(session.tokenHash(), candidate, now));
    }

    List<RefreshTokenV3RotationResult> results = runConcurrently(tasks);

    assertThat(results).hasSize(requestCount);

    assertThat(results)
        .filteredOn(result -> result.status() == RefreshTokenRotationStatus.ROTATED)
        .hasSize(1);

    assertThat(results)
        .filteredOn(result -> result.status() == RefreshTokenRotationStatus.REUSE_DETECTED)
        .hasSize(1);

    assertThat(results)
        .filteredOn(result -> result.status() == RefreshTokenRotationStatus.REVOKED)
        .hasSize(requestCount - 2);

    RefreshTokenV3FamilyMetadata family = readFamily(session.familyId());

    assertThat(family.status()).isEqualTo(RefreshTokenFamilyStatus.REVOKED);

    assertThat(family.expiresAt()).isEqualTo(session.expiresAt());
    assertThat(family.tenantContext()).isEqualTo(CONTEXT);

    assertThat(readToken(session.tokenHash()).state()).isEqualTo(RefreshTokenState.USED);

    assertThat(repository.findActive(session.tokenHash(), now)).isEmpty();

    for (int index = 0; index < results.size(); index++) {

      String candidate = candidates.get(index);

      RefreshTokenV3RotationResult result = results.get(index);

      if (result.status() == RefreshTokenRotationStatus.ROTATED) {

        assertThat(result.token())
            .contains(
                new VerifiedRefreshTokenV3(
                    USER_ID, session.familyId(), now, session.expiresAt(), CONTEXT));

        assertThat(family.currentTokenHash()).isEqualTo(candidate);

        assertThat(readToken(candidate).state()).isEqualTo(RefreshTokenState.ACTIVE);

        assertThat(readAbsoluteExpiration(RefreshTokenV3Codec.tokenKey(candidate)))
            .isEqualTo(session.expiresAt().toEpochMilli());

      } else {

        assertThat(result.token()).isEmpty();

        assertThat(template.hasKey(RefreshTokenV3Codec.tokenKey(candidate))).isFalse();
      }

      assertThat(repository.findActive(candidate, now)).isEmpty();
    }

    assertThat(readAbsoluteExpiration(RefreshTokenV3Codec.familyKey(session.familyId())))
        .isEqualTo(session.expiresAt().toEpochMilli());

    assertThat(readAbsoluteExpiration(RefreshTokenV3Codec.tokenKey(session.tokenHash())))
        .isEqualTo(session.expiresAt().toEpochMilli());
  }

  @Test
  @Timeout(60)
  @DisplayName("RotationとFamily失効が競合しても最終状態は失効となる")
  void revocationWinsAgainstConcurrentRotation() throws Exception {

    Session session = issueSession();

    String candidate = newCandidateHash();

    List<Callable<Object>> tasks =
        List.of(
            () -> repository.rotate(session.tokenHash(), candidate, now).status(),
            () -> repository.revokeFamily(session.tokenHash(), now));

    List<Object> results = runConcurrently(tasks);

    assertThat(results.get(0))
        .isIn(RefreshTokenRotationStatus.ROTATED, RefreshTokenRotationStatus.REVOKED);

    assertThat(results.get(1)).isEqualTo(true);

    RefreshTokenV3FamilyMetadata family = readFamily(session.familyId());

    assertThat(family.status()).isEqualTo(RefreshTokenFamilyStatus.REVOKED);

    assertThat(family.expiresAt()).isEqualTo(session.expiresAt());
    assertThat(family.tenantContext()).isEqualTo(CONTEXT);

    assertThat(repository.findActive(session.tokenHash(), now)).isEmpty();

    assertThat(repository.findActive(candidate, now)).isEmpty();

    if (results.get(0) == RefreshTokenRotationStatus.ROTATED) {

      assertThat(family.currentTokenHash()).isEqualTo(candidate);

      assertThat(readToken(session.tokenHash()).state()).isEqualTo(RefreshTokenState.USED);

      assertThat(readToken(candidate).state()).isEqualTo(RefreshTokenState.ACTIVE);

    } else {

      assertThat(family.currentTokenHash()).isEqualTo(session.tokenHash());

      assertThat(readToken(session.tokenHash()).state()).isEqualTo(RefreshTokenState.ACTIVE);

      assertThat(template.hasKey(RefreshTokenV3Codec.tokenKey(candidate))).isFalse();
    }

    assertThat(repository.revokeFamily(session.tokenHash(), now)).isFalse();
  }

  @Test
  @Timeout(60)
  @DisplayName("同一Familyの同時失効では1件のみ状態を変更する")
  void revokesExactlyOnceConcurrently() throws Exception {

    Session session = issueSession();

    String candidate = newCandidateHash();

    assertThat(repository.rotate(session.tokenHash(), candidate, now).status())
        .isEqualTo(RefreshTokenRotationStatus.ROTATED);

    int requestCount = 32;

    List<Callable<Boolean>> tasks = new ArrayList<>();

    for (int index = 0; index < requestCount; index++) {

      String target = index % 2 == 0 ? session.tokenHash() : candidate;

      tasks.add(() -> repository.revokeFamily(target, now));
    }

    List<Boolean> results = runConcurrently(tasks);

    assertThat(results).filteredOn(Boolean.TRUE::equals).hasSize(1);

    assertThat(results).filteredOn(Boolean.FALSE::equals).hasSize(requestCount - 1);

    RefreshTokenV3FamilyMetadata family = readFamily(session.familyId());

    assertThat(family.status()).isEqualTo(RefreshTokenFamilyStatus.REVOKED);

    assertThat(family.currentTokenHash()).isEqualTo(candidate);

    assertThat(family.expiresAt()).isEqualTo(session.expiresAt());
    assertThat(family.tenantContext()).isEqualTo(CONTEXT);

    assertThat(repository.findActive(session.tokenHash(), now)).isEmpty();

    assertThat(repository.findActive(candidate, now)).isEmpty();
  }

  @Test
  @Timeout(60)
  @DisplayName("同一会員の異なるFamilyは同時Rotationでも互いに独立する")
  void rotatesIndependentFamiliesConcurrently() throws Exception {

    int requestCount = 8;

    List<Session> sessions = new ArrayList<>();

    List<String> candidates = new ArrayList<>();

    List<Callable<RefreshTokenV3RotationResult>> tasks = new ArrayList<>();

    for (int index = 0; index < requestCount; index++) {

      Session session = issueSession();

      String candidate = newCandidateHash();

      sessions.add(session);

      candidates.add(candidate);

      tasks.add(() -> repository.rotate(session.tokenHash(), candidate, now));
    }

    List<RefreshTokenV3RotationResult> results = runConcurrently(tasks);

    assertThat(results)
        .hasSize(requestCount)
        .allSatisfy(
            result -> assertThat(result.status()).isEqualTo(RefreshTokenRotationStatus.ROTATED));

    for (int index = 0; index < requestCount; index++) {

      Session session = sessions.get(index);

      String candidate = candidates.get(index);

      RefreshTokenV3FamilyMetadata family = readFamily(session.familyId());

      assertThat(family.status()).isEqualTo(RefreshTokenFamilyStatus.ACTIVE);

      assertThat(family.currentTokenHash()).isEqualTo(candidate);

      assertThat(family.expiresAt()).isEqualTo(session.expiresAt());
      assertThat(family.tenantContext()).isEqualTo(CONTEXT);

      assertThat(repository.findActive(candidate, now))
          .contains(
              new VerifiedRefreshTokenV3(
                  USER_ID, session.familyId(), now, session.expiresAt(), CONTEXT));

      assertThat(repository.findActive(session.tokenHash(), now)).isEmpty();
    }

    Session first = sessions.getFirst();

    assertThat(repository.rotate(first.tokenHash(), newCandidateHash(), now).status())
        .isEqualTo(RefreshTokenRotationStatus.REUSE_DETECTED);

    assertThat(repository.findActive(candidates.getFirst(), now)).isEmpty();

    for (int index = 1; index < requestCount; index++) {

      assertThat(repository.findActive(candidates.get(index), now)).isPresent();
    }
  }

  @Test
  @Timeout(60)
  @DisplayName("Serviceの同時Rotationでは認証失敗を401として扱いFamilyを失効する")
  void rejectsConcurrentRotationAtServiceLayer() throws Exception {

    RefreshTokenService service =
        new RefreshTokenService(
            new RefreshTokenProperties(TTL),
            generator,
            hasher,
            repository,
            Clock.fixed(now, ZoneOffset.UTC));

    IssuedRefreshToken initial = service.issueRefreshToken(USER_ID);

    trackIssuedToken(initial);

    IssuedRefreshToken independent = service.issueRefreshToken(USER_ID);

    trackIssuedToken(independent);

    int requestCount = 8;

    List<Callable<Optional<RotatedRefreshToken>>> tasks = new ArrayList<>();

    for (int index = 0; index < requestCount; index++) {

      tasks.add(
          () -> {
            try {

              RotatedRefreshToken rotated = service.rotateRefreshToken(initial.tokenValue());

              trackIssuedToken(rotated.refreshToken());

              return Optional.of(rotated);

            } catch (BusinessException exception) {

              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString())
                  .doesNotContain(initial.tokenValue(), hasher.hash(initial.tokenValue()));

              return Optional.empty();
            }
          });
    }

    List<Optional<RotatedRefreshToken>> results = runConcurrently(tasks);

    List<RotatedRefreshToken> successful = results.stream().flatMap(Optional::stream).toList();

    assertThat(successful).hasSize(1);

    assertThat(results).filteredOn(Optional::isEmpty).hasSize(requestCount - 1);

    RotatedRefreshToken rotationResult = successful.getFirst();

    assertThat(rotationResult.userId()).isEqualTo(USER_ID);

    assertThat(rotationResult.tenantContext()).isEqualTo(TenantContext.account());

    IssuedRefreshToken rotated = rotationResult.refreshToken();

    assertThat(rotated.familyId()).isEqualTo(initial.familyId());

    assertThat(rotated.expiresAt()).isEqualTo(initial.expiresAt());

    assertThat(rotated.tokenValue()).isNotEqualTo(initial.tokenValue());

    assertThat(readFamily(initial.familyId()).status()).isEqualTo(RefreshTokenFamilyStatus.REVOKED);

    assertThatThrownBy(() -> service.verifyRefreshToken(initial.tokenValue()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));

    assertThatThrownBy(() -> service.verifyRefreshToken(rotated.tokenValue()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));

    assertThat(service.verifyRefreshToken(independent.tokenValue()).familyId())
        .isEqualTo(independent.familyId());
  }

  private Session issueSession() {

    UUID familyId = UUID.randomUUID();

    String tokenHash = newCandidateHash();

    Instant expiresAt = now.plus(TTL);

    cleanupKeys.add(RefreshTokenV3Codec.familyKey(familyId));

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            USER_ID, familyId, RefreshTokenFamilyStatus.ACTIVE, tokenHash, now, expiresAt, CONTEXT);

    RefreshTokenRecord token =
        new RefreshTokenRecord(familyId, RefreshTokenState.ACTIVE, now, expiresAt);

    assertThat(repository.saveInitial(family, token))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);

    return new Session(familyId, tokenHash, expiresAt);
  }

  private String newCandidateHash() {

    String tokenHash = hasher.hash(generator.generate());

    cleanupKeys.add(RefreshTokenV3Codec.tokenKey(tokenHash));

    return tokenHash;
  }

  private void trackIssuedToken(IssuedRefreshToken issued) {

    cleanupKeys.add(RefreshTokenV3Codec.tokenKey(hasher.hash(issued.tokenValue())));

    cleanupKeys.add(RefreshTokenV3Codec.familyKey(issued.familyId()));
  }

  private RefreshTokenV3FamilyMetadata readFamily(UUID familyId) {

    String value = template.opsForValue().get(RefreshTokenV3Codec.familyKey(familyId));

    assertThat(value).isNotNull();

    return RefreshTokenV3Codec.decodeFamily(value);
  }

  private RefreshTokenRecord readToken(String tokenHash) {

    String value = template.opsForValue().get(RefreshTokenV3Codec.tokenKey(tokenHash));

    assertThat(value).isNotNull();

    return RefreshTokenV3Codec.decodeToken(value);
  }

  private static long readAbsoluteExpiration(String key) {

    DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    script.setScriptText("return redis.call('PEXPIRETIME', KEYS[1])");

    script.setResultType(Long.class);

    Long expiration = template.execute(script, List.of(key));

    assertThat(expiration).isNotNull();

    return expiration;
  }

  private static <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {

    CountDownLatch ready = new CountDownLatch(tasks.size());

    CountDownLatch start = new CountDownLatch(1);

    List<Future<T>> futures = new ArrayList<>();

    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {

      try {

        for (Callable<T> task : tasks) {

          futures.add(
              executor.submit(
                  () -> {
                    ready.countDown();

                    if (!start.await(15, TimeUnit.SECONDS)) {

                      throw new IllegalStateException("Concurrent request start timed out.");
                    }

                    return task.call();
                  }));
        }

        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

        start.countDown();

        List<T> results = new ArrayList<>();

        for (Future<T> future : futures) {

          results.add(future.get(15, TimeUnit.SECONDS));
        }

        return results;

      } finally {

        start.countDown();

        futures.forEach(future -> future.cancel(true));
      }
    }
  }

  private record Session(UUID familyId, String tokenHash, Instant expiresAt) {}
}
