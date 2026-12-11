package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.request.VerifyEmailRequest;
import com.sisa.domain.auth.dto.response.VerifyEmailResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.verification.VerificationResult;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DisplayName("メールアドレス認証統合テスト")
class EmailVerificationIntegrationTest {

  private static final String RAW_PASSWORD = "TestPassword123!";
  private static final String DISPLAY_NAME = "テストユーザー";
  private static final String REDIS_KEY_PREFIX = "auth:email-verification:";

  private static final String COOLDOWN_KEY_PREFIX = "auth:email-verification:cooldown:";

  private static final String RESEND_COUNT_KEY_PREFIX = "auth:email-verification:resend-count:";

  private final String email = "verify-integration-" + UUID.randomUUID() + "@example.com";

  @Autowired private AuthService authService;

  @Autowired private SignupTransactionService signupTransactionService;

  @Autowired private UserRepository userRepository;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private PlatformTransactionManager transactionManager;

  @PersistenceContext private EntityManager entityManager;

  @MockitoSpyBean private EmailVerificationService emailVerificationService;

  private Long userId;

  private String verificationCode;

  @BeforeEach
  void setUp() {

    SignupTransactionResult result =
        signupTransactionService.signup(new SignupRequest(email, RAW_PASSWORD, DISPLAY_NAME));

    userId = result.userId();

    verificationCode = emailVerificationService.issueCode(userId);
  }

  @AfterEach
  void cleanUp() {

    if (userId == null) {
      return;
    }

    redisTemplate.delete(
        List.of(redisKey(), COOLDOWN_KEY_PREFIX + userId, RESEND_COUNT_KEY_PREFIX + userId));

    jdbcTemplate.update("DELETE FROM oauth_accounts WHERE user_id = ?", userId);

    jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", userId);

    jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
  }

  @Test
  @DisplayName("メール認証に成功すると会員情報がACTIVEとして保存される")
  void persistsActiveUserAfterSuccessfulVerification() {

    VerifyEmailRequest request =
        new VerifyEmailRequest(
            "  " + email.toUpperCase(Locale.ROOT) + "  ", RAW_PASSWORD, verificationCode);

    VerifyEmailResponse response = authService.verifyEmail(request);

    User user = findUser();

    assertThat(response.userId()).isEqualTo(userId);
    assertThat(response.email()).isEqualTo(email);
    assertThat(response.status()).isEqualTo(UserStatus.ACTIVE);

    assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
    assertThat(user.getEmailVerifiedAt()).isNotNull();
    assertThat(response.emailVerifiedAt()).isNotNull();

    assertThat(
            Duration.between(response.emailVerifiedAt(), user.getEmailVerifiedAt())
                .abs()
                .toMillis())
        .isLessThan(1000L);

    assertThat(redisTemplate.hasKey(redisKey())).isFalse();
  }

  @Test
  @DisplayName("パスワードが不正な場合はRedisの認証情報を変更しない")
  void preservesVerificationDataWhenPasswordIsIncorrect() {

    Map<Object, Object> originalData = redisTemplate.opsForHash().entries(redisKey());

    Long originalTtl = redisTemplate.getExpire(redisKey(), TimeUnit.MILLISECONDS);

    VerifyEmailRequest request =
        new VerifyEmailRequest(email, "WrongPassword123!", verificationCode);

    assertBusinessError(request, AuthErrorCode.EMAIL_VERIFICATION_FAILED);

    assertPendingUser();

    assertThat(redisTemplate.opsForHash().entries(redisKey())).isEqualTo(originalData);

    assertThat(redisTemplate.getExpire(redisKey(), TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(originalTtl);
  }

  @Test
  @DisplayName("認証コードが不正な場合は失敗回数のみ増加する")
  void incrementsAttemptsForIncorrectCode() {

    Object originalHash = redisTemplate.opsForHash().get(redisKey(), "codeHash");

    Long originalTtl = redisTemplate.getExpire(redisKey(), TimeUnit.MILLISECONDS);

    assertBusinessError(createRequest(incorrectCode()), AuthErrorCode.VERIFICATION_CODE_INVALID);

    assertPendingUser();

    Map<Object, Object> verificationData = redisTemplate.opsForHash().entries(redisKey());

    assertThat(verificationData)
        .containsEntry("attempts", "1")
        .containsEntry("codeHash", originalHash);

    assertThat(redisTemplate.getExpire(redisKey(), TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(originalTtl);
  }

  @Test
  @DisplayName("有効期限が切れた認証コードでは認証できない")
  void rejectsExpiredVerificationCode() throws InterruptedException {

    assertThat(redisTemplate.expire(redisKey(), Duration.ofMillis(1))).isTrue();

    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();

    while (Boolean.TRUE.equals(redisTemplate.hasKey(redisKey())) && System.nanoTime() < deadline) {

      Thread.sleep(10);
    }

    assertThat(redisTemplate.hasKey(redisKey())).isFalse();

    assertBusinessError(createRequest(verificationCode), AuthErrorCode.VERIFICATION_CODE_EXPIRED);

    assertPendingUser();
  }

  @Test
  @DisplayName("認証情報が存在しない場合は会員を有効化しない")
  void rejectsMissingVerificationCode() {

    redisTemplate.delete(redisKey());

    assertBusinessError(createRequest(verificationCode), AuthErrorCode.VERIFICATION_CODE_EXPIRED);

    assertPendingUser();
  }

  @Test
  @DisplayName("認証失敗回数が5回に達すると正しいコードでも認証できない")
  void rejectsVerificationAfterMaximumAttempts() {

    for (int attempt = 1; attempt <= 5; attempt++) {

      AuthErrorCode expectedError =
          attempt < 5
              ? AuthErrorCode.VERIFICATION_CODE_INVALID
              : AuthErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED;

      assertBusinessError(createRequest(incorrectCode()), expectedError);

      assertThat(redisTemplate.opsForHash().get(redisKey(), "attempts"))
          .isEqualTo(Integer.toString(attempt));

      assertPendingUser();
    }

    assertBusinessError(
        createRequest(verificationCode), AuthErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED);

    assertPendingUser();

    assertThat(redisTemplate.opsForHash().get(redisKey(), "attempts")).isEqualTo("5");
  }

  @Test
  @DisplayName("認証済み会員は同じ認証コードを再利用できない")
  void preventsVerificationCodeReuse() {

    authService.verifyEmail(createRequest(verificationCode));

    LocalDateTime originalVerifiedAt = findUser().getEmailVerifiedAt();

    assertBusinessError(createRequest(verificationCode), AuthErrorCode.EMAIL_VERIFICATION_FAILED);

    User user = findUser();

    assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(user.getEmailVerifiedAt()).isEqualTo(originalVerifiedAt);

    assertThat(redisTemplate.hasKey(redisKey())).isFalse();

    verify(emailVerificationService, times(1)).verifyCode(userId, verificationCode);
  }

  @Test
  @DisplayName("存在しないメールアドレスでは認証できない")
  void rejectsUnknownUser() {

    VerifyEmailRequest request =
        new VerifyEmailRequest(
            "unknown-" + UUID.randomUUID() + "@example.com", RAW_PASSWORD, verificationCode);

    assertBusinessError(request, AuthErrorCode.EMAIL_VERIFICATION_FAILED);

    assertPendingUser();
  }

  @Test
  @DisplayName("利用停止中の会員はメール認証できない")
  void rejectsSuspendedUser() {

    jdbcTemplate.update(
        "UPDATE users SET status = ? WHERE id = ?", UserStatus.SUSPENDED.name(), userId);

    Map<Object, Object> originalData = redisTemplate.opsForHash().entries(redisKey());

    assertBusinessError(createRequest(verificationCode), AuthErrorCode.EMAIL_VERIFICATION_FAILED);

    User user = findUser();

    assertThat(user.getStatus()).isEqualTo(UserStatus.SUSPENDED);

    assertThat(user.getEmailVerifiedAt()).isNull();

    assertThat(redisTemplate.opsForHash().entries(redisKey())).isEqualTo(originalData);
  }

  @Test
  @DisplayName("同一会員への並行認証リクエストは一方のみ成功する")
  void allowsOnlyOneConcurrentVerification() throws Exception {

    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);

    ExecutorService executor = Executors.newFixedThreadPool(2);

    try {
      Future<VerificationAttempt> first = executor.submit(() -> attemptVerification(ready, start));

      Future<VerificationAttempt> second = executor.submit(() -> attemptVerification(ready, start));

      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      List<VerificationAttempt> attempts =
          List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));

      assertThat(attempts)
          .extracting(VerificationAttempt::errorCode)
          .containsExactlyInAnyOrder(null, AuthErrorCode.EMAIL_VERIFICATION_FAILED);

      assertThat(attempts)
          .filteredOn(attempt -> attempt.response() != null)
          .singleElement()
          .satisfies(
              attempt -> {
                assertThat(attempt.response().userId()).isEqualTo(userId);

                assertThat(attempt.response().status()).isEqualTo(UserStatus.ACTIVE);

                assertThat(attempt.response().emailVerifiedAt()).isNotNull();
              });

      User user = findUser();

      assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);

      assertThat(user.getEmailVerifiedAt()).isNotNull();

      assertThat(redisTemplate.hasKey(redisKey())).isFalse();

      verify(emailVerificationService, times(1)).verifyCode(userId, verificationCode);

    } finally {

      start.countDown();

      executor.shutdownNow();

      assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
    }
  }

  @ParameterizedTest
  @MethodSource("redisInfrastructureFailures")
  @DisplayName("Redis障害時には会員のPENDING状態を維持する")
  void preservesPendingUserWhenRedisFails(RuntimeException failure) {

    doThrow(failure).when(emailVerificationService).verifyCode(userId, verificationCode);

    assertBusinessError(createRequest(verificationCode), AuthErrorCode.VERIFICATION_UNAVAILABLE);

    assertPendingUser();
  }

  @Test
  @DisplayName("Redis認証成功後にDBコミットが失敗すると会員情報はロールバックされる")
  void rollsBackUserWhenDatabaseCommitFails() {

    doAnswer(
            invocation -> {
              VerificationResult result = (VerificationResult) invocation.callRealMethod();

              assertThat(result).isEqualTo(VerificationResult.SUCCESS);

              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();

              TransactionSynchronizationManager.registerSynchronization(
                  new TransactionSynchronization() {

                    @Override
                    public void beforeCommit(boolean readOnly) {

                      entityManager.flush();

                      String currentStatus =
                          jdbcTemplate.queryForObject(
                              "SELECT status FROM users WHERE id = ?", String.class, userId);

                      assertThat(currentStatus).isEqualTo("ACTIVE");

                      throw new IllegalStateException("Simulated failure before database commit.");
                    }
                  });

              return result;
            })
        .when(emailVerificationService)
        .verifyCode(userId, verificationCode);

    assertThatThrownBy(() -> authService.verifyEmail(createRequest(verificationCode)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Simulated failure before database commit.");

    assertPendingUser();

    assertThat(redisTemplate.hasKey(redisKey())).isFalse();
  }

  @Test
  @DisplayName("既存のトランザクション内ではメール認証サービスを実行できない")
  void rejectsVerificationInsideExistingTransaction() {

    TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transactionTemplate.executeWithoutResult(
                    status -> authService.verifyEmail(createRequest(verificationCode))))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertPendingUser();

    assertThat(redisTemplate.hasKey(redisKey())).isTrue();
  }

  private VerificationAttempt attemptVerification(CountDownLatch ready, CountDownLatch start)
      throws InterruptedException {

    ready.countDown();

    if (!start.await(15, TimeUnit.SECONDS)) {
      throw new IllegalStateException("Concurrent verification synchronization timed out.");
    }

    try {

      VerifyEmailResponse response = authService.verifyEmail(createRequest(verificationCode));

      return new VerificationAttempt(response, null);

    } catch (BusinessException exception) {

      return new VerificationAttempt(null, exception.getErrorCode());
    }
  }

  private VerifyEmailRequest createRequest(String code) {

    return new VerifyEmailRequest(email, RAW_PASSWORD, code);
  }

  private String incorrectCode() {

    return "000000".equals(verificationCode) ? "000001" : "000000";
  }

  private User findUser() {

    return userRepository.findById(userId).orElseThrow();
  }

  private void assertPendingUser() {

    User user = findUser();

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

    assertThat(user.getEmailVerifiedAt()).isNull();
  }

  private void assertBusinessError(VerifyEmailRequest request, AuthErrorCode expectedError) {

    assertThatThrownBy(() -> authService.verifyEmail(request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expectedError));
  }

  private String redisKey() {

    return REDIS_KEY_PREFIX + userId;
  }

  private static Stream<RuntimeException> redisInfrastructureFailures() {

    return Stream.of(
        new RedisConnectionFailureException("Simulated Redis connection failure."),
        new QueryTimeoutException("Simulated Redis command timeout."));
  }

  private record VerificationAttempt(VerifyEmailResponse response, ErrorCode errorCode) {}
}
