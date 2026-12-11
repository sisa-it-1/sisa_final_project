package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sisa.domain.auth.config.EmailVerificationProperties;
import com.sisa.domain.auth.repository.EmailVerificationRepository;
import com.sisa.domain.auth.verification.VerificationCodeGenerator;
import com.sisa.domain.auth.verification.VerificationCodeHasher;
import com.sisa.domain.auth.verification.VerificationResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("メール認証サービスRedis統合テスト")
class EmailVerificationServiceIntegrationTest {

  private static final String REDIS_IMAGE = "redis:8.4.9-alpine";
  private static final int REDIS_PORT = 6379;

  private static final String KEY_PREFIX = "auth:email-verification:";

  private static final String SECRET = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

  private static final Duration TTL = Duration.ofMinutes(5);
  private static final int MAX_ATTEMPTS = 5;

  private static final AtomicLong USER_IDS = new AtomicLong(1000L);

  private static GenericContainer<?> redis;
  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate redisTemplate;

  private static VerificationCodeHasher codeHasher;
  private static EmailVerificationRepository verificationRepository;
  private static EmailVerificationService verificationService;

  private long userId;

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

    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            TTL, MAX_ATTEMPTS, SECRET, Duration.ofSeconds(60), Duration.ofHours(1), 3);
    codeHasher = new VerificationCodeHasher(properties);

    verificationRepository = new EmailVerificationRepository(redisTemplate, properties);

    verificationService =
        new EmailVerificationService(
            new VerificationCodeGenerator(), codeHasher, verificationRepository);
  }

  @BeforeEach
  void setUp() {
    userId = USER_IDS.incrementAndGet();
  }

  @AfterEach
  void cleanUp() {
    redisTemplate.delete(createKey(userId));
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
  @DisplayName("認証コードのHMACと失敗回数がRedisに保存され有効期限が設定される")
  void storesHashedCodeWithTtl() {
    String code = verificationService.issueCode(userId);

    String key = createKey(userId);

    Map<Object, Object> entries = redisTemplate.opsForHash().entries(key);

    assertThat(code).matches("[0-9]{6}");

    assertThat(entries)
        .hasSize(2)
        .containsEntry("codeHash", codeHasher.hash(userId, code))
        .containsEntry("attempts", "0");

    assertThat(entries.values()).doesNotContain(code);

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(290_000L, 300_000L);
  }

  @Test
  @DisplayName("正しい認証コードで認証でき使用済みコードは再利用できない")
  void verifiesAndConsumesCode() {
    String code = verificationService.issueCode(userId);

    assertThat(verificationService.verifyCode(userId, code)).isEqualTo(VerificationResult.SUCCESS);

    assertThat(redisTemplate.hasKey(createKey(userId))).isFalse();

    assertThat(verificationService.verifyCode(userId, code))
        .isEqualTo(VerificationResult.EXPIRED_OR_NOT_FOUND);
  }

  @Test
  @DisplayName("認証コードが発行されていない場合は認証できない")
  void rejectsMissingCode() {
    assertThat(verificationService.verifyCode(userId, "123456"))
        .isEqualTo(VerificationResult.EXPIRED_OR_NOT_FOUND);
  }

  @Test
  @DisplayName("誤った認証コードで失敗回数が増加し有効期限は延長されない")
  void incrementsAttemptsWithoutExtendingTtl() {
    String code = verificationService.issueCode(userId);
    String wrongCode = differentCode(code);

    String key = createKey(userId);

    redisTemplate.expire(key, Duration.ofSeconds(30));

    assertThat(verificationService.verifyCode(userId, wrongCode))
        .isEqualTo(VerificationResult.INVALID_CODE);

    assertThat(redisTemplate.opsForHash().get(key, "attempts")).isEqualTo("1");

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 30_000L);
  }

  @Test
  @DisplayName("認証に4回失敗しても上限に達する前であれば認証できる")
  void allowsCorrectCodeBeforeAttemptLimit() {
    String code = verificationService.issueCode(userId);
    String wrongCode = differentCode(code);

    for (int i = 0; i < MAX_ATTEMPTS - 1; i++) {
      assertThat(verificationService.verifyCode(userId, wrongCode))
          .isEqualTo(VerificationResult.INVALID_CODE);
    }

    assertThat(redisTemplate.opsForHash().get(createKey(userId), "attempts")).isEqualTo("4");

    assertThat(verificationService.verifyCode(userId, code)).isEqualTo(VerificationResult.SUCCESS);
  }

  @Test
  @DisplayName("認証失敗回数が5回に達した場合は正しいコードでも認証できない")
  void rejectsCodeAfterMaximumAttempts() {
    String code = verificationService.issueCode(userId);
    String wrongCode = differentCode(code);

    for (int i = 0; i < MAX_ATTEMPTS - 1; i++) {
      assertThat(verificationService.verifyCode(userId, wrongCode))
          .isEqualTo(VerificationResult.INVALID_CODE);
    }

    assertThat(verificationService.verifyCode(userId, wrongCode))
        .isEqualTo(VerificationResult.ATTEMPTS_EXCEEDED);

    assertThat(verificationService.verifyCode(userId, code))
        .isEqualTo(VerificationResult.ATTEMPTS_EXCEEDED);

    assertThat(verificationService.verifyCode(userId, wrongCode))
        .isEqualTo(VerificationResult.ATTEMPTS_EXCEEDED);

    assertThat(redisTemplate.opsForHash().get(createKey(userId), "attempts")).isEqualTo("5");

    assertThat(redisTemplate.hasKey(createKey(userId))).isTrue();

    assertThat(redisTemplate.getExpire(createKey(userId), TimeUnit.MILLISECONDS)).isPositive();
  }

  @Test
  @DisplayName("有効期限が切れた認証コードは使用できない")
  void rejectsExpiredCode() {
    EmailVerificationProperties shortTtlProperties =
        new EmailVerificationProperties(
            Duration.ofSeconds(1),
            MAX_ATTEMPTS,
            SECRET,
            Duration.ofSeconds(60),
            Duration.ofHours(1),
            3);

    EmailVerificationService shortTtlService =
        new EmailVerificationService(
            new VerificationCodeGenerator(),
            new VerificationCodeHasher(shortTtlProperties),
            new EmailVerificationRepository(redisTemplate, shortTtlProperties));

    String code = shortTtlService.issueCode(userId);

    assertTimeoutPreemptively(
        Duration.ofSeconds(10),
        () -> {
          while (Boolean.TRUE.equals(redisTemplate.hasKey(createKey(userId)))) {
            Thread.sleep(25);
          }
        });

    assertThat(shortTtlService.verifyCode(userId, code))
        .isEqualTo(VerificationResult.EXPIRED_OR_NOT_FOUND);
  }

  @Test
  @DisplayName("認証コードの再発行により旧コードが無効化される")
  void invalidatesOldCodeWhenReissued() {
    String oldCode = verificationService.issueCode(userId);

    verificationService.verifyCode(userId, differentCode(oldCode));

    String key = createKey(userId);

    redisTemplate.expire(key, Duration.ofSeconds(30));

    String newCode = verificationService.issueCode(userId);

    assertThat(newCode).isNotEqualTo(oldCode);

    assertThat(redisTemplate.opsForHash().get(key, "codeHash"))
        .isEqualTo(codeHasher.hash(userId, newCode));

    assertThat(redisTemplate.opsForHash().get(key, "attempts")).isEqualTo("0");

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(290_000L, 300_000L);

    assertThat(verificationService.verifyCode(userId, oldCode))
        .isEqualTo(VerificationResult.INVALID_CODE);

    assertThat(verificationService.verifyCode(userId, newCode))
        .isEqualTo(VerificationResult.SUCCESS);
  }

  @Test
  @DisplayName("同じ認証コードの再発行では失敗回数と有効期限が初期化されない")
  void rejectsReissuingIdenticalCode() {
    String code = verificationService.issueCode(userId);

    verificationService.verifyCode(userId, differentCode(code));

    String key = createKey(userId);

    redisTemplate.expire(key, Duration.ofSeconds(30));

    String codeHash = codeHasher.hash(userId, code);

    assertThat(verificationRepository.save(userId, codeHash)).isFalse();

    assertThat(redisTemplate.opsForHash().get(key, "codeHash")).isEqualTo(codeHash);

    assertThat(redisTemplate.opsForHash().get(key, "attempts")).isEqualTo("1");

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 30_000L);
  }

  @Test
  @DisplayName("異なるユーザーの認証情報は独立して管理される")
  void isolatesVerificationDataByUser() {
    long anotherUserId = USER_IDS.incrementAndGet();

    try {
      String code = verificationService.issueCode(userId);

      String anotherCode = verificationService.issueCode(anotherUserId);

      assertThat(redisTemplate.hasKey(createKey(userId))).isTrue();

      assertThat(redisTemplate.hasKey(createKey(anotherUserId))).isTrue();

      assertThat(verificationService.verifyCode(userId, differentCode(code)))
          .isEqualTo(VerificationResult.INVALID_CODE);

      assertThat(redisTemplate.opsForHash().get(createKey(anotherUserId), "attempts"))
          .isEqualTo("0");

      assertThat(verificationService.verifyCode(userId, code))
          .isEqualTo(VerificationResult.SUCCESS);

      assertThat(redisTemplate.hasKey(createKey(anotherUserId))).isTrue();

      assertThat(verificationService.verifyCode(anotherUserId, anotherCode))
          .isEqualTo(VerificationResult.SUCCESS);

    } finally {
      redisTemplate.delete(createKey(anotherUserId));
    }
  }

  @Test
  @DisplayName("同時に正しい認証コードを送信しても1件のみ認証に成功する")
  void allowsOnlyOneSuccessfulConcurrentVerification() throws Exception {

    String code = verificationService.issueCode(userId);

    List<VerificationResult> results = runConcurrentVerifications(code, 2);

    assertThat(results)
        .containsExactlyInAnyOrder(
            VerificationResult.SUCCESS, VerificationResult.EXPIRED_OR_NOT_FOUND);

    assertThat(redisTemplate.hasKey(createKey(userId))).isFalse();
  }

  @Test
  @DisplayName("同時に誤った認証コードを送信しても失敗回数の上限が維持される")
  void enforcesAttemptLimitUnderConcurrency() throws Exception {

    String code = verificationService.issueCode(userId);

    String wrongCode = differentCode(code);

    List<VerificationResult> results = runConcurrentVerifications(wrongCode, 10);

    long invalidCount =
        results.stream().filter(result -> result == VerificationResult.INVALID_CODE).count();

    long exceededCount =
        results.stream().filter(result -> result == VerificationResult.ATTEMPTS_EXCEEDED).count();

    assertThat(results).hasSize(10);

    assertThat(invalidCount).isEqualTo(4L);

    assertThat(exceededCount).isEqualTo(6L);

    assertThat(redisTemplate.opsForHash().get(createKey(userId), "attempts")).isEqualTo("5");

    assertThat(verificationService.verifyCode(userId, code))
        .isEqualTo(VerificationResult.ATTEMPTS_EXCEEDED);
  }

  private List<VerificationResult> runConcurrentVerifications(String code, int requestCount)
      throws Exception {

    ExecutorService executor = Executors.newFixedThreadPool(requestCount);

    CountDownLatch ready = new CountDownLatch(requestCount);
    CountDownLatch start = new CountDownLatch(1);

    try {
      List<Future<VerificationResult>> futures = new ArrayList<>();

      for (int i = 0; i < requestCount; i++) {
        futures.add(
            executor.submit(
                () -> {
                  ready.countDown();

                  if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent verification start timed out.");
                  }

                  return verificationService.verifyCode(userId, code);
                }));
      }

      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      List<VerificationResult> results = new ArrayList<>();

      for (Future<VerificationResult> future : futures) {
        results.add(future.get(10, TimeUnit.SECONDS));
      }

      return results;

    } finally {
      start.countDown();
      executor.shutdownNow();
    }
  }

  private static String createKey(long userId) {
    return KEY_PREFIX + userId;
  }

  private static String differentCode(String code) {
    return "000000".equals(code) ? "000001" : "000000";
  }
}
