package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.dto.request.ResendVerificationRequest;
import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.request.VerifyEmailRequest;
import com.sisa.domain.auth.dto.response.ResendVerificationResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.InitialVerificationCodeUnavailableException;
import com.sisa.domain.auth.repository.EmailVerificationRepository;
import com.sisa.domain.auth.verification.VerificationCodeHasher;
import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.domain.auth.verification.VerificationResult;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DisplayName("メール認証コード再発行統合テスト")
class EmailVerificationResendIntegrationTest {

  private static final String RESEND_URL = "/api/auth/resend-verification-code";

  private static final String RAW_PASSWORD = "TestPassword123!";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String REDIS_KEY_PREFIX = "auth:email-verification:";

  private static final String COOLDOWN_KEY_PREFIX = "auth:email-verification:cooldown:";

  private static final String RESEND_COUNT_KEY_PREFIX = "auth:email-verification:resend-count:";

  private final String email = "resend-integration-" + UUID.randomUUID() + "@example.com";

  @Autowired private AuthService authService;

  @Autowired private SignupTransactionService signupTransactionService;

  @Autowired
  private InitialEmailVerificationTransactionService initialEmailVerificationTransactionService;

  @Autowired private UserRepository userRepository;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private VerificationCodeHasher codeHasher;

  @Autowired private PlatformTransactionManager transactionManager;

  @Autowired private MockMvc mockMvc;

  @MockitoSpyBean private EmailVerificationService emailVerificationService;

  @MockitoSpyBean private EmailVerificationRepository verificationRepository;

  @MockitoBean private VerificationMailService verificationMailService;

  private Long userId;

  private String initialCode;

  @BeforeEach
  void setUp() {

    SignupTransactionResult result =
        signupTransactionService.signup(new SignupRequest(email, RAW_PASSWORD, DISPLAY_NAME));

    userId = result.userId();

    initialCode = initialEmailVerificationTransactionService.issueCode(userId, email);
  }

  @AfterEach
  void cleanUp() {

    if (userId == null) return;

    deleteVerificationKeys();

    jdbcTemplate.update("DELETE FROM oauth_accounts WHERE user_id = ?", userId);

    jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", userId);

    jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
  }

  @Test
  @DisplayName("認証コード再発行後も会員のPENDING状態を維持する")
  void resendsVerificationCodeAndPreservesPendingUser() {

    clearCooldown();

    ResendVerificationResponse response =
        authService.resendVerificationCode(
            new ResendVerificationRequest(
                "  " + email.toUpperCase(Locale.ROOT) + "  ", RAW_PASSWORD));

    assertResendResponse(response);

    assertPendingUser();

    assertThat(redisTemplate.opsForHash().entries(redisKey()))
        .hasSize(2)
        .containsEntry("attempts", "0");

    assertThat(redisTemplate.opsForHash().get(redisKey(), "codeHash"))
        .isNotEqualTo(codeHasher.hash(userId, initialCode));

    assertThat(redisTemplate.getExpire(redisKey(), TimeUnit.MILLISECONDS))
        .isBetween(290_000L, 300_000L);

    assertThat(redisTemplate.opsForValue().get(countKey())).isEqualTo("1");

    assertThat(redisTemplate.hasKey(cooldownKey())).isTrue();

    verify(verificationMailService).sendVerificationCode(eq(email), anyString());
  }

  @Test
  @DisplayName("パスワード不一致時は認証情報を変更せずメールを送信しない")
  void rejectsIncorrectPasswordWithoutChangingRedis() {

    clearCooldown();

    Map<Object, Object> originalData = redisTemplate.opsForHash().entries(redisKey());

    Long originalTtl = redisTemplate.getExpire(redisKey(), TimeUnit.MILLISECONDS);

    assertResendError(
        new ResendVerificationRequest(email, "WrongPassword123!"),
        AuthErrorCode.VERIFICATION_RESEND_FAILED);

    assertPendingUser();

    assertThat(redisTemplate.opsForHash().entries(redisKey())).isEqualTo(originalData);

    assertThat(redisTemplate.getExpire(redisKey(), TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(originalTtl);

    assertThat(redisTemplate.hasKey(countKey())).isFalse();

    assertThat(redisTemplate.hasKey(cooldownKey())).isFalse();

    assertNoResendOrMail();
  }

  @Test
  @DisplayName("存在しない会員への再発行を拒否する")
  void rejectsUnknownUser() {

    ResendVerificationRequest request =
        new ResendVerificationRequest(
            "unknown-" + UUID.randomUUID() + "@example.com", RAW_PASSWORD);

    assertResendError(request, AuthErrorCode.VERIFICATION_RESEND_FAILED);

    assertNoResendOrMail();
  }

  @Test
  @DisplayName("ローカル認証情報が存在しない場合は再発行を拒否する")
  void rejectsUserWithoutLocalCredential() {

    jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", userId);

    clearCooldown();

    assertResendError(createResendRequest(), AuthErrorCode.VERIFICATION_RESEND_FAILED);

    assertPendingUser();

    assertThat(redisTemplate.hasKey(countKey())).isFalse();

    assertNoResendOrMail();
  }

  @Test
  @DisplayName("ACTIVE会員の再発行および初回発行を拒否する")
  void rejectsCodeIssuanceForActiveUser() {

    authService.verifyEmail(createVerifyRequest(initialCode));

    clearCooldown();

    assertResendError(createResendRequest(), AuthErrorCode.VERIFICATION_RESEND_FAILED);

    assertThatThrownBy(() -> initialEmailVerificationTransactionService.issueCode(userId, email))
        .isInstanceOf(InitialVerificationCodeUnavailableException.class);

    assertThat(findUser().getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(redisTemplate.hasKey(redisKey())).isFalse();

    assertThat(redisTemplate.hasKey(countKey())).isFalse();

    assertNoResendOrMail();
  }

  @Test
  @DisplayName("利用停止中の会員への再発行を拒否する")
  void rejectsSuspendedUser() {

    jdbcTemplate.update(
        "UPDATE users SET status = ? WHERE id = ?", UserStatus.SUSPENDED.name(), userId);

    clearCooldown();

    Map<Object, Object> originalData = redisTemplate.opsForHash().entries(redisKey());

    assertResendError(createResendRequest(), AuthErrorCode.VERIFICATION_RESEND_FAILED);

    assertThat(findUser().getStatus()).isEqualTo(UserStatus.SUSPENDED);

    assertThat(redisTemplate.opsForHash().entries(redisKey())).isEqualTo(originalData);

    assertNoResendOrMail();
  }

  @Test
  @DisplayName("再発行後は旧コードで認証できず新しいコードで認証できる")
  void verifiesEmailUsingResentCode() {

    clearCooldown();

    authService.resendVerificationCode(createResendRequest());

    String newCode = captureSentCode();

    assertThat(newCode).isNotEqualTo(initialCode);

    assertVerificationError(initialCode, AuthErrorCode.VERIFICATION_CODE_INVALID);

    assertPendingUser();

    assertThat(authService.verifyEmail(createVerifyRequest(newCode)).status())
        .isEqualTo(UserStatus.ACTIVE);

    assertThat(findUser().getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(findUser().getEmailVerifiedAt()).isNotNull();

    assertThat(redisTemplate.hasKey(redisKey())).isFalse();

    assertThat(redisTemplate.opsForValue().get(countKey())).isEqualTo("1");
  }

  @Test
  @DisplayName("認証コード期限切れ後も再発行によって認証できる")
  void recoversAfterVerificationCodeExpires() throws InterruptedException {

    assertThat(redisTemplate.expire(redisKey(), Duration.ofMillis(1))).isTrue();

    awaitExpiration(redisKey());

    clearCooldown();

    authService.resendVerificationCode(createResendRequest());

    String newCode = captureSentCode();

    assertThat(authService.verifyEmail(createVerifyRequest(newCode)).status())
        .isEqualTo(UserStatus.ACTIVE);
  }

  @Test
  @DisplayName("認証失敗回数の上限到達後も再発行によって認証できる")
  void recoversAfterMaximumVerificationAttempts() {

    String wrongCode = "000000".equals(initialCode) ? "000001" : "000000";

    for (int attempt = 1; attempt <= 5; attempt++) {

      AuthErrorCode expectedError =
          attempt < 5
              ? AuthErrorCode.VERIFICATION_CODE_INVALID
              : AuthErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED;

      assertVerificationError(wrongCode, expectedError);
    }

    assertThat(redisTemplate.opsForHash().get(redisKey(), "attempts")).isEqualTo("5");

    assertVerificationError(initialCode, AuthErrorCode.VERIFICATION_ATTEMPTS_EXCEEDED);

    clearCooldown();

    authService.resendVerificationCode(createResendRequest());

    String newCode = captureSentCode();

    assertThat(newCode).isNotEqualTo(initialCode);

    assertThat(redisTemplate.opsForHash().get(redisKey(), "attempts")).isEqualTo("0");

    assertThat(authService.verifyEmail(createVerifyRequest(newCode)).status())
        .isEqualTo(UserStatus.ACTIVE);
  }

  @Test
  @DisplayName("同時再発行リクエストでは一方のみ成功する")
  void allowsOnlyOneConcurrentResend() throws Exception {

    clearCooldown();

    CountDownLatch entered = new CountDownLatch(1);

    CountDownLatch release = new CountDownLatch(1);

    pauseAfterRedisResend(entered, release);

    runOverlappingRequests(
        () -> assertResendResponse(authService.resendVerificationCode(createResendRequest())),
        () -> assertResendError(createResendRequest(), AuthErrorCode.VERIFICATION_RESEND_COOLDOWN),
        entered,
        release);

    assertPendingUser();

    assertThat(redisTemplate.opsForValue().get(countKey())).isEqualTo("1");

    verify(verificationMailService, times(1)).sendVerificationCode(eq(email), anyString());
  }

  @Test
  @DisplayName("メール認証が先に完了した場合は再発行を拒否する")
  void rejectsResendWhenVerificationWins() throws Exception {

    clearCooldown();

    CountDownLatch entered = new CountDownLatch(1);

    CountDownLatch release = new CountDownLatch(1);

    doAnswer(
            invocation -> {
              VerificationResult result = (VerificationResult) invocation.callRealMethod();

              assertThat(result).isEqualTo(VerificationResult.SUCCESS);

              holdTransaction(entered, release);

              return result;
            })
        .when(emailVerificationService)
        .verifyCode(userId, initialCode);

    runOverlappingRequests(
        () ->
            assertThat(authService.verifyEmail(createVerifyRequest(initialCode)).status())
                .isEqualTo(UserStatus.ACTIVE),
        () -> assertResendError(createResendRequest(), AuthErrorCode.VERIFICATION_RESEND_FAILED),
        entered,
        release);

    assertThat(findUser().getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(redisTemplate.hasKey(redisKey())).isFalse();

    assertThat(redisTemplate.hasKey(countKey())).isFalse();

    assertNoResendOrMail();
  }

  @Test
  @DisplayName("再発行が先に完了した場合は旧認証コードを拒否する")
  void rejectsOldCodeWhenResendWins() throws Exception {

    clearCooldown();

    CountDownLatch entered = new CountDownLatch(1);

    CountDownLatch release = new CountDownLatch(1);

    pauseAfterRedisResend(entered, release);

    runOverlappingRequests(
        () -> assertResendResponse(authService.resendVerificationCode(createResendRequest())),
        () -> assertVerificationError(initialCode, AuthErrorCode.VERIFICATION_CODE_INVALID),
        entered,
        release);

    assertPendingUser();

    String newCode = captureSentCode();

    assertThat(newCode).isNotEqualTo(initialCode);

    assertThat(authService.verifyEmail(createVerifyRequest(newCode)).status())
        .isEqualTo(UserStatus.ACTIVE);
  }

  @Test
  @DisplayName("再発行が先に実行された場合は遅延した初回発行を拒否する")
  void preventsConcurrentInitialIssueAfterResend() throws Exception {

    // 会員登録のみ完了した状態を再現する。
    deleteVerificationKeys();

    CountDownLatch entered = new CountDownLatch(1);

    CountDownLatch release = new CountDownLatch(1);

    pauseAfterRedisResend(entered, release);

    runOverlappingRequests(
        () -> assertResendResponse(authService.resendVerificationCode(createResendRequest())),
        () ->
            assertThatThrownBy(
                    () -> initialEmailVerificationTransactionService.issueCode(userId, email))
                .isInstanceOf(InitialVerificationCodeUnavailableException.class),
        entered,
        release);

    String newCode = captureSentCode();

    assertPendingUser();

    assertThat(redisTemplate.opsForHash().get(redisKey(), "codeHash"))
        .isEqualTo(codeHasher.hash(userId, newCode));

    assertThat(redisTemplate.opsForValue().get(countKey())).isEqualTo("1");
  }

  @Test
  @DisplayName("初回発行が先に実行された場合は間隔制限によって再発行を拒否する")
  void rejectsConcurrentResendAfterInitialIssue() throws Exception {

    deleteVerificationKeys();

    CountDownLatch entered = new CountDownLatch(1);

    CountDownLatch release = new CountDownLatch(1);

    doAnswer(
            invocation -> {
              String code = (String) invocation.callRealMethod();

              holdTransaction(entered, release);

              return code;
            })
        .when(emailVerificationService)
        .issueCode(userId);

    runOverlappingRequests(
        () ->
            assertThat(initialEmailVerificationTransactionService.issueCode(userId, email))
                .matches("[0-9]{6}"),
        () -> assertResendError(createResendRequest(), AuthErrorCode.VERIFICATION_RESEND_COOLDOWN),
        entered,
        release);

    assertPendingUser();

    assertThat(redisTemplate.hasKey(redisKey())).isTrue();

    assertThat(redisTemplate.hasKey(cooldownKey())).isTrue();

    assertThat(redisTemplate.hasKey(countKey())).isFalse();

    verifyNoInteractions(verificationMailService);
  }

  @ParameterizedTest
  @MethodSource("redisInfrastructureFailures")
  @DisplayName("Redis障害時は503を返し認証メールを送信しない")
  void returnsServiceUnavailableWhenRedisFails(RuntimeException failure) throws Exception {

    clearCooldown();

    Map<Object, Object> originalData = redisTemplate.opsForHash().entries(redisKey());

    doThrow(failure).when(verificationRepository).resend(eq(userId), anyString());

    String request =
        """
        {
          "email": "%s",
          "password": "%s"
        }
        """
            .formatted(email, RAW_PASSWORD);

    mockMvc
        .perform(
            post(RESEND_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_UNAVAILABLE"));

    assertPendingUser();

    assertThat(redisTemplate.opsForHash().entries(redisKey())).isEqualTo(originalData);

    assertThat(redisTemplate.hasKey(countKey())).isFalse();

    verifyNoInteractions(verificationMailService);
  }

  @Test
  @DisplayName("DBコミット前に障害が発生した場合もRedisの更新は取り消されない")
  void preservesRedisUpdateWhenDatabaseCommitFails() {

    clearCooldown();

    String originalHash = codeHasher.hash(userId, initialCode);

    doAnswer(
            invocation -> {
              String code = (String) invocation.callRealMethod();

              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();

              TransactionSynchronizationManager.registerSynchronization(
                  new TransactionSynchronization() {

                    @Override
                    public void beforeCommit(boolean readOnly) {

                      throw new IllegalStateException("Simulated failure before database commit.");
                    }
                  });

              return code;
            })
        .when(emailVerificationService)
        .resendCode(userId);

    assertThatThrownBy(() -> authService.resendVerificationCode(createResendRequest()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Simulated failure before database commit.");

    assertPendingUser();

    assertThat(redisTemplate.opsForHash().get(redisKey(), "codeHash")).isNotEqualTo(originalHash);

    assertThat(redisTemplate.opsForValue().get(countKey())).isEqualTo("1");

    assertThat(redisTemplate.hasKey(cooldownKey())).isTrue();

    verifyNoInteractions(verificationMailService);
  }

  @Test
  @DisplayName("認証メール送信はDBトランザクション終了後に実行される")
  void sendsMailOutsideDatabaseTransaction() {

    clearCooldown();

    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

              String code = invocation.getArgument(1, String.class);

              assertThat(redisTemplate.opsForHash().get(redisKey(), "codeHash"))
                  .isEqualTo(codeHasher.hash(userId, code));

              assertThat(redisTemplate.opsForValue().get(countKey())).isEqualTo("1");

              return null;
            })
        .when(verificationMailService)
        .sendVerificationCode(eq(email), anyString());

    assertResendResponse(authService.resendVerificationCode(createResendRequest()));

    verify(verificationMailService).sendVerificationCode(eq(email), anyString());
  }

  @Test
  @DisplayName("既存トランザクション内では再発行サービスを実行できない")
  void rejectsResendInsideExistingTransaction() {

    clearCooldown();

    TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transactionTemplate.executeWithoutResult(
                    status -> authService.resendVerificationCode(createResendRequest())))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertPendingUser();

    assertThat(redisTemplate.hasKey(countKey())).isFalse();

    assertNoResendOrMail();
  }

  private void pauseAfterRedisResend(CountDownLatch entered, CountDownLatch release) {

    doAnswer(
            invocation -> {
              String code = (String) invocation.callRealMethod();

              holdTransaction(entered, release);

              return code;
            })
        .when(emailVerificationService)
        .resendCode(userId);
  }

  private static void holdTransaction(CountDownLatch entered, CountDownLatch release)
      throws InterruptedException {

    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();

    entered.countDown();

    if (!release.await(20, TimeUnit.SECONDS)) {

      throw new IllegalStateException("Transaction synchronization timed out.");
    }
  }

  private void runOverlappingRequests(
      Runnable firstRequest, Runnable secondRequest, CountDownLatch entered, CountDownLatch release)
      throws Exception {

    ExecutorService executor = Executors.newFixedThreadPool(2);

    CountDownLatch secondStarted = new CountDownLatch(1);

    try {

      Future<?> first = executor.submit(firstRequest);

      assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();

      Future<?> second =
          executor.submit(
              () -> {
                secondStarted.countDown();

                secondRequest.run();
              });

      assertThat(secondStarted.await(10, TimeUnit.SECONDS)).isTrue();

      // 最初のトランザクションが終了するまで
      // 後続リクエストは完了できない。
      assertThatThrownBy(() -> second.get(300, TimeUnit.MILLISECONDS))
          .isInstanceOf(TimeoutException.class);

      release.countDown();

      first.get(60, TimeUnit.SECONDS);

      second.get(60, TimeUnit.SECONDS);

    } finally {

      release.countDown();

      executor.shutdownNow();

      assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
    }
  }

  private String captureSentCode() {

    org.mockito.ArgumentCaptor<String> captor = org.mockito.ArgumentCaptor.forClass(String.class);

    verify(verificationMailService).sendVerificationCode(eq(email), captor.capture());

    String code = captor.getValue();

    assertThat(code).matches("[0-9]{6}");

    return code;
  }

  private ResendVerificationRequest createResendRequest() {

    return new ResendVerificationRequest(email, RAW_PASSWORD);
  }

  private VerifyEmailRequest createVerifyRequest(String code) {

    return new VerifyEmailRequest(email, RAW_PASSWORD, code);
  }

  private void assertResendResponse(ResendVerificationResponse response) {

    assertThat(response.userId()).isEqualTo(userId);

    assertThat(response.email()).isEqualTo(email);

    assertThat(response.status()).isEqualTo(UserStatus.PENDING);

    assertThat(response.verificationDeliveryStatus()).isEqualTo(VerificationDeliveryStatus.SENT);
  }

  private void assertResendError(ResendVerificationRequest request, AuthErrorCode expectedError) {

    assertThatThrownBy(() -> authService.resendVerificationCode(request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expectedError));
  }

  private void assertVerificationError(String code, AuthErrorCode expectedError) {

    assertThatThrownBy(() -> authService.verifyEmail(createVerifyRequest(code)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expectedError));
  }

  private void assertNoResendOrMail() {

    verify(verificationRepository, never()).resend(anyLong(), anyString());

    verifyNoInteractions(verificationMailService);
  }

  private User findUser() {

    return userRepository.findById(userId).orElseThrow();
  }

  private void assertPendingUser() {

    User user = findUser();

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

    assertThat(user.getEmailVerifiedAt()).isNull();
  }

  private void awaitExpiration(String key) throws InterruptedException {

    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();

    while (Boolean.TRUE.equals(redisTemplate.hasKey(key)) && System.nanoTime() < deadline) {

      Thread.sleep(25);
    }

    assertThat(redisTemplate.hasKey(key)).isFalse();
  }

  private void clearCooldown() {

    redisTemplate.delete(cooldownKey());
  }

  private void deleteVerificationKeys() {

    redisTemplate.delete(List.of(redisKey(), cooldownKey(), countKey()));
  }

  private String redisKey() {

    return REDIS_KEY_PREFIX + userId;
  }

  private String cooldownKey() {

    return COOLDOWN_KEY_PREFIX + userId;
  }

  private String countKey() {

    return RESEND_COUNT_KEY_PREFIX + userId;
  }

  private static Stream<RuntimeException> redisInfrastructureFailures() {

    return Stream.of(
        new RedisConnectionFailureException("Simulated Redis connection failure."),
        new QueryTimeoutException("Simulated Redis command timeout."));
  }
}
