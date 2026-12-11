package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.sisa.domain.auth.config.EmailVerificationProperties;
import com.sisa.domain.auth.repository.EmailVerificationRepository;
import com.sisa.domain.auth.verification.VerificationCodeGenerator;
import com.sisa.domain.auth.verification.VerificationCodeHasher;
import com.sisa.domain.auth.verification.VerificationResendResult;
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
  private static final String COOLDOWN_KEY_PREFIX = "auth:email-verification:cooldown:";

  private static final String RESEND_COUNT_KEY_PREFIX = "auth:email-verification:resend-count:";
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
    deleteVerificationKeys(userId);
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

    redisTemplate.delete(createCooldownKey(userId));

    String newCode = differentCode(oldCode);

    VerificationResendResult result =
        verificationRepository.resend(userId, codeHasher.hash(userId, newCode));

    assertThat(result).isEqualTo(VerificationResendResult.SUCCESS);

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
  @DisplayName("同じ認証コードの再発行では認証情報が変更されない")
  void rejectsReissuingIdenticalCode() {

    String code = verificationService.issueCode(userId);

    verificationService.verifyCode(userId, differentCode(code));

    String key = createKey(userId);

    redisTemplate.expire(key, Duration.ofSeconds(30));

    redisTemplate.delete(createCooldownKey(userId));

    String codeHash = codeHasher.hash(userId, code);

    assertThat(verificationRepository.resend(userId, codeHash))
        .isEqualTo(VerificationResendResult.DUPLICATE_CODE);

    assertThat(redisTemplate.opsForHash().get(key, "codeHash")).isEqualTo(codeHash);

    assertThat(redisTemplate.opsForHash().get(key, "attempts")).isEqualTo("1");

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 30_000L);

    assertThat(redisTemplate.hasKey(createCooldownKey(userId))).isFalse();

    assertThat(redisTemplate.hasKey(createResendCountKey(userId))).isFalse();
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

  @Test
  @DisplayName("初回発行時に再発行間隔が設定される")
  void setsCooldownOnInitialIssue() {

    verificationService.issueCode(userId);

    String cooldownKey = createCooldownKey(userId);

    assertThat(redisTemplate.opsForValue().get(cooldownKey)).isEqualTo("1");

    assertThat(redisTemplate.getExpire(cooldownKey, TimeUnit.MILLISECONDS))
        .isBetween(55_000L, 60_000L);

    assertThat(redisTemplate.hasKey(createResendCountKey(userId))).isFalse();
  }

  @Test
  @DisplayName("初回発行処理は既存の認証情報を上書きしない")
  void preventsInitialIssueFromOverwritingCode() {

    String code = verificationService.issueCode(userId);

    String anotherCode = differentCode(code);

    String key = createKey(userId);

    assertThat(verificationRepository.save(userId, codeHasher.hash(userId, anotherCode))).isFalse();

    assertThat(redisTemplate.opsForHash().get(key, "codeHash"))
        .isEqualTo(codeHasher.hash(userId, code));
  }

  @Test
  @DisplayName("再発行間隔の制限中は再発行できない")
  void rejectsResendDuringCooldown() {

    String code = verificationService.issueCode(userId);

    String anotherCode = differentCode(code);

    String key = createKey(userId);

    verificationService.verifyCode(userId, anotherCode);

    Map<Object, Object> before = redisTemplate.opsForHash().entries(key);

    Long ttlBefore = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);

    String cooldownKey = createCooldownKey(userId);

    Long cooldownBefore = redisTemplate.getExpire(cooldownKey, TimeUnit.MILLISECONDS);

    assertThat(verificationRepository.resend(userId, codeHasher.hash(userId, anotherCode)))
        .isEqualTo(VerificationResendResult.COOLDOWN);

    assertThat(redisTemplate.opsForHash().entries(key)).isEqualTo(before);

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(ttlBefore);

    assertThat(redisTemplate.getExpire(cooldownKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(cooldownBefore);

    assertThat(redisTemplate.hasKey(createResendCountKey(userId))).isFalse();
  }

  @Test
  @DisplayName("初回再発行時に再発行回数と制限期間が設定される")
  void createsResendCountOnFirstResend() {

    String code = verificationService.issueCode(userId);

    redisTemplate.delete(createCooldownKey(userId));

    String anotherCode = differentCode(code);

    assertThat(verificationRepository.resend(userId, codeHasher.hash(userId, anotherCode)))
        .isEqualTo(VerificationResendResult.SUCCESS);

    String countKey = createResendCountKey(userId);

    assertThat(redisTemplate.opsForValue().get(countKey)).isEqualTo("1");

    assertThat(redisTemplate.getExpire(countKey, TimeUnit.MILLISECONDS))
        .isBetween(3_590_000L, 3_600_000L);

    assertThat(redisTemplate.getExpire(createCooldownKey(userId), TimeUnit.MILLISECONDS))
        .isBetween(55_000L, 60_000L);
  }

  @Test
  @DisplayName("最大再発行回数に達した場合は再発行できない")
  void rejectsResendAfterMaximumCount() {

    String code = verificationService.issueCode(userId);

    for (int i = 0; i < 3; i++) {

      redisTemplate.delete(createCooldownKey(userId));

      code = differentCode(code);

      assertThat(verificationRepository.resend(userId, codeHasher.hash(userId, code)))
          .isEqualTo(VerificationResendResult.SUCCESS);
    }

    redisTemplate.delete(createCooldownKey(userId));

    String countKey = createResendCountKey(userId);

    Map<Object, Object> before = redisTemplate.opsForHash().entries(createKey(userId));

    String rejectedCode = differentCode(code);

    assertThat(verificationRepository.resend(userId, codeHasher.hash(userId, rejectedCode)))
        .isEqualTo(VerificationResendResult.LIMIT_EXCEEDED);

    assertThat(redisTemplate.opsForValue().get(countKey)).isEqualTo("3");

    assertThat(redisTemplate.opsForHash().entries(createKey(userId))).isEqualTo(before);

    assertThat(redisTemplate.hasKey(createCooldownKey(userId))).isFalse();
  }

  @Test
  @DisplayName("再発行によって回数制限の有効期限は延長されない")
  void doesNotExtendResendWindow() {

    String firstCode = verificationService.issueCode(userId);

    redisTemplate.delete(createCooldownKey(userId));

    String secondCode = differentCode(firstCode);

    assertThat(verificationRepository.resend(userId, codeHasher.hash(userId, secondCode)))
        .isEqualTo(VerificationResendResult.SUCCESS);

    String countKey = createResendCountKey(userId);

    redisTemplate.expire(countKey, Duration.ofMinutes(30));

    redisTemplate.delete(createCooldownKey(userId));

    String thirdCode = differentCode(secondCode);

    assertThat(verificationRepository.resend(userId, codeHasher.hash(userId, thirdCode)))
        .isEqualTo(VerificationResendResult.SUCCESS);

    assertThat(redisTemplate.opsForValue().get(countKey)).isEqualTo("2");

    assertThat(redisTemplate.getExpire(countKey, TimeUnit.MILLISECONDS)).isBetween(1L, 1_800_000L);
  }

  @Test
  @DisplayName("認証情報が削除されても再発行回数制限は維持される")
  void keepsResendCountAfterVerificationDataDeletion() {

    String code = verificationService.issueCode(userId);

    for (int i = 0; i < 3; i++) {

      redisTemplate.delete(createCooldownKey(userId));

      code = differentCode(code);

      assertThat(verificationRepository.resend(userId, codeHasher.hash(userId, code)))
          .isEqualTo(VerificationResendResult.SUCCESS);
    }

    redisTemplate.delete(createKey(userId));
    redisTemplate.delete(createCooldownKey(userId));

    assertThat(redisTemplate.hasKey(createKey(userId))).isFalse();

    assertThat(verificationRepository.resend(userId, codeHasher.hash(userId, "123456")))
        .isEqualTo(VerificationResendResult.LIMIT_EXCEEDED);

    assertThat(redisTemplate.opsForValue().get(createResendCountKey(userId))).isEqualTo("3");

    assertThat(redisTemplate.hasKey(createKey(userId))).isFalse();
  }

  @Test
  @DisplayName("同時再発行リクエストでは1件のみ成功する")
  void allowsOnlyOneConcurrentResend() throws Exception {

    String initialCode = verificationService.issueCode(userId);

    redisTemplate.delete(createCooldownKey(userId));

    String newCode = differentCode(initialCode);

    String codeHash = codeHasher.hash(userId, newCode);

    ExecutorService executor = Executors.newFixedThreadPool(2);

    CountDownLatch ready = new CountDownLatch(2);

    CountDownLatch start = new CountDownLatch(1);

    try {

      List<Future<VerificationResendResult>> futures = new ArrayList<>();

      for (int i = 0; i < 2; i++) {

        futures.add(
            executor.submit(
                () -> {
                  ready.countDown();

                  if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent resend start timed out.");
                  }

                  return verificationRepository.resend(userId, codeHash);
                }));
      }

      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      List<VerificationResendResult> results = new ArrayList<>();

      for (Future<VerificationResendResult> future : futures) {
        results.add(future.get(10, TimeUnit.SECONDS));
      }

      assertThat(results)
          .containsExactlyInAnyOrder(
              VerificationResendResult.SUCCESS, VerificationResendResult.COOLDOWN);

      assertThat(redisTemplate.opsForValue().get(createResendCountKey(userId))).isEqualTo("1");

    } finally {
      start.countDown();
      executor.shutdownNow();
    }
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

  private static String createCooldownKey(long userId) {
    return COOLDOWN_KEY_PREFIX + userId;
  }

  private static String createResendCountKey(long userId) {
    return RESEND_COUNT_KEY_PREFIX + userId;
  }

  private static void deleteVerificationKeys(long userId) {
    redisTemplate.delete(
        List.of(createKey(userId), createCooldownKey(userId), createResendCountKey(userId)));
  }
}
