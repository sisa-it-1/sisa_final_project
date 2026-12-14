package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.mail.error.MailErrorCode;
import com.sisa.support.container.TestcontainersConfiguration;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DisplayName("会員登録サービス統合テスト")
class AuthServiceIntegrationTest {

  private static final String RAW_PASSWORD = "TestPassword123!";
  private static final String DISPLAY_NAME = "テストユーザー";

  private final String email = "signup-" + UUID.randomUUID() + "@example.com";

  @Autowired private AuthService authService;

  @Autowired private UserRepository userRepository;

  @Autowired private LocalCredentialRepository localCredentialRepository;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private PlatformTransactionManager transactionManager;

  @MockitoSpyBean private PasswordEncoder passwordEncoder;

  @MockitoBean private EmailVerificationService emailVerificationService;

  @MockitoBean private VerificationMailService verificationMailService;

  @BeforeEach
  void setUpVerificationServices() {

    when(emailVerificationService.issueCode(anyLong())).thenReturn("012345");
  }

  @AfterEach
  void cleanUp() {
    jdbcTemplate.update(
        """
        DELETE FROM oauth_accounts
        WHERE user_id IN (
            SELECT id FROM users WHERE email = ?
        )
        """,
        email);

    jdbcTemplate.update(
        """
        DELETE FROM local_credentials
        WHERE user_id IN (
            SELECT id FROM users WHERE email = ?
        )
        """,
        email);

    jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
  }

  @Test
  @DisplayName("会員情報と認証情報がデータベースに登録される")
  void persistsUserAndCredential() {
    SignupResponse response = authService.signup(createSignupRequest());

    User user = userRepository.findByEmail(email).orElseThrow();

    LocalCredential credential = localCredentialRepository.findById(user.getId()).orElseThrow();

    assertThat(response.userId()).isEqualTo(user.getId());
    assertThat(response.email()).isEqualTo(email);
    assertThat(response.displayName()).isEqualTo(DISPLAY_NAME);
    assertThat(response.status()).isEqualTo(UserStatus.PENDING);
    assertThat(response.verificationDeliveryStatus()).isEqualTo(VerificationDeliveryStatus.SENT);

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);
    assertThat(user.getEmailVerifiedAt()).isNull();
    assertThat(user.getCreatedAt()).isNotNull();
    assertThat(user.getUpdatedAt()).isNotNull();

    assertThat(credential.getUserId()).isEqualTo(user.getId());

    assertThat(countUsers()).isEqualTo(1L);
    assertThat(countLocalCredentials()).isEqualTo(1L);
  }

  @Test
  @DisplayName("パスワードがBCryptでハッシュ化されて保存される")
  void storesEncodedPassword() {
    SignupResponse response = authService.signup(createSignupRequest());

    LocalCredential credential =
        localCredentialRepository.findById(response.userId()).orElseThrow();

    String passwordHash = credential.getPasswordHash();

    assertThat(passwordHash).isNotEqualTo(RAW_PASSWORD).startsWith("{bcrypt}");

    assertThat(passwordEncoder.matches(RAW_PASSWORD, passwordHash)).isTrue();

    assertThat(passwordEncoder.matches("WrongPassword123!", passwordHash)).isFalse();
  }

  @Test
  @DisplayName("メールアドレスと表示名を正規化して保存する")
  void persistsNormalizedUserInformation() {
    SignupRequest request =
        new SignupRequest(
            "  " + email.toUpperCase(Locale.ROOT) + "  ", RAW_PASSWORD, "  " + DISPLAY_NAME + "  ");

    SignupResponse response = authService.signup(request);

    User user = userRepository.findByEmail(email).orElseThrow();

    assertThat(user.getEmail()).isEqualTo(email);
    assertThat(user.getDisplayName()).isEqualTo(DISPLAY_NAME);

    assertThat(response.email()).isEqualTo(email);
    assertThat(response.displayName()).isEqualTo(DISPLAY_NAME);
  }

  @Test
  @DisplayName("同じメールアドレスで重複登録できない")
  void rejectsDuplicateSignup() {
    authService.signup(createSignupRequest());

    SignupRequest duplicateRequest =
        new SignupRequest(email.toUpperCase(Locale.ROOT), "AnotherPassword123!", "別のユーザー");

    assertThatThrownBy(() -> authService.signup(duplicateRequest))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.EMAIL_ALREADY_EXISTS));

    assertThat(countUsers()).isEqualTo(1L);
    assertThat(countLocalCredentials()).isEqualTo(1L);

    User user = userRepository.findByEmail(email).orElseThrow();

    assertThat(user.getDisplayName()).isEqualTo(DISPLAY_NAME);

    LocalCredential credential = localCredentialRepository.findById(user.getId()).orElseThrow();

    assertThat(passwordEncoder.matches(RAW_PASSWORD, credential.getPasswordHash())).isTrue();

    verify(emailVerificationService, times(1)).issueCode(anyLong());

    verify(verificationMailService, times(1)).sendVerificationCode(anyString(), anyString());
  }

  @Test
  @DisplayName("認証情報の保存に失敗すると会員情報もロールバックされる")
  void rollsBackUserWhenCredentialSaveFails() {
    // password_hashのVARCHAR(255)制約を意図的に違反する。
    doReturn("x".repeat(256)).when(passwordEncoder).encode(RAW_PASSWORD);

    assertThatThrownBy(() -> authService.signup(createSignupRequest()))
        .isInstanceOfSatisfying(
            DataIntegrityViolationException.class,
            exception ->
                assertThat(exception.getMostSpecificCause())
                    .isInstanceOfSatisfying(
                        SQLException.class,
                        sqlException -> assertThat(sqlException.getErrorCode()).isEqualTo(1406)));

    assertThat(userRepository.existsByEmail(email)).isFalse();

    assertThat(countUsers()).isZero();
    assertThat(countLocalCredentials()).isZero();

    verifyNoInteractions(emailVerificationService, verificationMailService);
  }

  @Test
  @DisplayName("同じメールアドレスによる並行登録は一方のみ成功する")
  void allowsOnlyOneConcurrentSignup() throws Exception {
    CountDownLatch duplicateChecksCompleted = new CountDownLatch(2);

    String passwordHash = passwordEncoder.encode(RAW_PASSWORD);

    // 両方のリクエストが事前の重複確認を通過するまで待機する。
    doAnswer(
            invocation -> {
              duplicateChecksCompleted.countDown();

              if (!duplicateChecksCompleted.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent signup synchronization timed out.");
              }

              return passwordHash;
            })
        .when(passwordEncoder)
        .encode(RAW_PASSWORD);

    ExecutorService executor = Executors.newFixedThreadPool(2);

    try {
      Future<SignupAttempt> first = executor.submit(this::attemptSignup);

      Future<SignupAttempt> second = executor.submit(this::attemptSignup);

      List<SignupAttempt> attempts =
          List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));

      assertThat(attempts)
          .extracting(SignupAttempt::errorCode)
          .containsExactlyInAnyOrder(null, AuthErrorCode.EMAIL_ALREADY_EXISTS);

      assertThat(attempts)
          .filteredOn(attempt -> attempt.response() != null)
          .singleElement()
          .satisfies(
              attempt -> {
                assertThat(attempt.response().email()).isEqualTo(email);

                assertThat(attempt.response().status()).isEqualTo(UserStatus.PENDING);
              });

      assertThat(duplicateChecksCompleted.getCount()).isZero();

      assertThat(countUsers()).isEqualTo(1L);
      assertThat(countLocalCredentials()).isEqualTo(1L);

      User user = userRepository.findByEmail(email).orElseThrow();

      LocalCredential credential = localCredentialRepository.findById(user.getId()).orElseThrow();

      assertThat(passwordEncoder.matches(RAW_PASSWORD, credential.getPasswordHash())).isTrue();

      verify(emailVerificationService, times(1)).issueCode(anyLong());

      verify(verificationMailService, times(1)).sendVerificationCode(anyString(), anyString());
    } finally {
      executor.shutdownNow();

      assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  @DisplayName("メール会員登録時にOAuth認証情報は作成されない")
  void doesNotCreateOAuthAccountForLocalSignup() {
    authService.signup(createSignupRequest());

    assertThat(countUsers()).isEqualTo(1L);
    assertThat(countLocalCredentials()).isEqualTo(1L);
    assertThat(countOAuthAccounts()).isZero();
  }

  @Test
  @DisplayName("会員登録コミット後に認証コードを発行しトランザクション外でメールを送信する")
  void issuesVerificationCodeAfterDatabaseCommit() {

    TransactionTemplate independentTransaction = new TransactionTemplate(transactionManager);

    independentTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    independentTransaction.setReadOnly(true);

    doAnswer(
            invocation -> {
              long issuedUserId = invocation.getArgument(0, Long.class);

              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();

              // 独立したトランザクションから登録済みデータを確認する。
              independentTransaction.executeWithoutResult(
                  status -> {
                    User user = userRepository.findById(issuedUserId).orElseThrow();

                    assertThat(user.getEmail()).isEqualTo(email);

                    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

                    assertThat(countUsers()).isEqualTo(1L);

                    assertThat(countLocalCredentials()).isEqualTo(1L);
                  });

              return "012345";
            })
        .when(emailVerificationService)
        .issueCode(anyLong());

    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

              return null;
            })
        .when(verificationMailService)
        .sendVerificationCode(email, "012345");

    SignupResponse response = authService.signup(createSignupRequest());

    assertThat(response.verificationDeliveryStatus()).isEqualTo(VerificationDeliveryStatus.SENT);

    verify(emailVerificationService).issueCode(response.userId());

    verify(verificationMailService).sendVerificationCode(email, "012345");
  }

  @Test
  @DisplayName("Redis障害が発生してもPENDING会員情報は維持される")
  void preservesPendingUserWhenRedisFails() {

    when(emailVerificationService.issueCode(anyLong()))
        .thenThrow(new RedisConnectionFailureException("Redis connection failed."));

    SignupResponse response = authService.signup(createSignupRequest());

    assertThat(response.verificationDeliveryStatus())
        .isEqualTo(VerificationDeliveryStatus.NOT_SENT);

    assertThat(response.status()).isEqualTo(UserStatus.PENDING);

    User user = userRepository.findByEmail(email).orElseThrow();

    assertThat(user.getId()).isEqualTo(response.userId());

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

    assertThat(user.getEmailVerifiedAt()).isNull();

    assertThat(countUsers()).isEqualTo(1L);

    assertThat(countLocalCredentials()).isEqualTo(1L);

    verify(emailVerificationService).issueCode(response.userId());

    verifyNoInteractions(verificationMailService);
  }

  @Test
  @DisplayName("メール送信障害が発生してもPENDING会員情報は維持される")
  void preservesPendingUserWhenEmailDeliveryFails() {

    doThrow(new BusinessException(MailErrorCode.MAIL_SEND_FAILED))
        .when(verificationMailService)
        .sendVerificationCode(email, "012345");

    SignupResponse response = authService.signup(createSignupRequest());

    assertThat(response.verificationDeliveryStatus())
        .isEqualTo(VerificationDeliveryStatus.NOT_CONFIRMED);

    assertThat(response.status()).isEqualTo(UserStatus.PENDING);

    User user = userRepository.findByEmail(email).orElseThrow();

    assertThat(user.getId()).isEqualTo(response.userId());

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

    assertThat(user.getEmailVerifiedAt()).isNull();

    assertThat(countUsers()).isEqualTo(1L);

    assertThat(countLocalCredentials()).isEqualTo(1L);

    verify(emailVerificationService).issueCode(response.userId());

    verify(verificationMailService).sendVerificationCode(email, "012345");
  }

  private SignupRequest createSignupRequest() {
    return new SignupRequest(email, RAW_PASSWORD, DISPLAY_NAME);
  }

  private SignupAttempt attemptSignup() {
    try {
      SignupResponse response = authService.signup(createSignupRequest());

      return new SignupAttempt(response, null);

    } catch (BusinessException exception) {
      return new SignupAttempt(null, exception.getErrorCode());
    }
  }

  private long countUsers() {
    return jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);
  }

  private long countLocalCredentials() {
    return jdbcTemplate.queryForObject(
        """
        SELECT COUNT(*)
        FROM local_credentials lc
        INNER JOIN users u ON lc.user_id = u.id
        WHERE u.email = ?
        """,
        Long.class,
        email);
  }

  private long countOAuthAccounts() {
    return jdbcTemplate.queryForObject(
        """
        SELECT COUNT(*)
        FROM oauth_accounts oa
        INNER JOIN users u ON oa.user_id = u.id
        WHERE u.email = ?
        """,
        Long.class,
        email);
  }

  private record SignupAttempt(SignupResponse response, ErrorCode errorCode) {}

  @Test
  @DisplayName("既存のトランザクション内では会員登録サービスを実行できない")
  void rejectsSignupInsideExistingTransaction() {
    TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transactionTemplate.executeWithoutResult(
                    status -> authService.signup(createSignupRequest())))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertThat(userRepository.existsByEmail(email)).isFalse();

    assertThat(countUsers()).isZero();

    assertThat(countLocalCredentials()).isZero();

    verifyNoInteractions(emailVerificationService, verificationMailService);
  }
}
