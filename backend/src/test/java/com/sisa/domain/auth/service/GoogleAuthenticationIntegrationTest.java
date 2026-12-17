package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.entity.OAuthAccount;
import com.sisa.domain.auth.entity.OAuthProvider;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleChallenge;
import com.sisa.domain.auth.google.GoogleChallengeSecrets;
import com.sisa.domain.auth.google.GoogleIdTokenVerifier;
import com.sisa.domain.auth.google.GoogleIdentity;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.auth.repository.OAuthAccountRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.support.container.TestcontainersConfiguration;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
    properties = {
      "app.auth.google.enabled=true",
      "app.auth.google.client-id=123-example.apps.googleusercontent.com"
    })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@Timeout(60)
@DisplayName("Google会員認証・DBトランザクション統合テスト")
class GoogleAuthenticationIntegrationTest {

  private static final String DISPLAY_NAME = "Googleユーザー";

  private static final String LOCAL_DISPLAY_NAME = "Localユーザー";

  private static final String RAW_PASSWORD = "TestPassword123!";

  private static final String NONCE = "A".repeat(43);

  private static final String CREDENTIAL = "mock.google.id-token";

  private static final String CHALLENGE_KEY_PREFIX = "auth:google:challenge:v1:";

  private final Set<String> fixtureEmails = new HashSet<>();

  private final Set<String> challengeKeys = new HashSet<>();

  @Autowired private GoogleAuthenticationTransactionService googleAuthenticationTransactionService;

  @Autowired private GoogleAuthenticationService googleAuthenticationService;

  @Autowired private GoogleChallengeService googleChallengeService;

  @Autowired private GoogleChallengeSecrets googleChallengeSecrets;

  @Autowired private SignupTransactionService signupTransactionService;

  @Autowired private LocalAuthenticationService localAuthenticationService;

  @Autowired private UserRepository userRepository;

  @Autowired private OAuthAccountRepository oauthAccountRepository;

  @Autowired private LocalCredentialRepository localCredentialRepository;

  @Autowired private PlatformTransactionManager transactionManager;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private StringRedisTemplate redisTemplate;

  @MockitoBean private GoogleIdTokenVerifier googleIdTokenVerifier;

  @AfterEach
  void cleanUp() {

    try {

      if (!challengeKeys.isEmpty()) {

        redisTemplate.delete(challengeKeys);
      }

    } finally {

      for (String email : fixtureEmails) {

        List<Long> userIds =
            jdbcTemplate.queryForList("SELECT id FROM users WHERE email = ?", Long.class, email);

        for (Long userId : userIds) {

          jdbcTemplate.update("DELETE FROM oauth_accounts WHERE user_id = ?", userId);

          jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", userId);

          jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
        }
      }
    }
  }

  @Test
  @DisplayName("Google新規会員を登録しLocal認証情報を作成しない")
  void registersNewGoogleUser() {

    String email = uniqueEmail();

    String subject = uniqueSubject();

    AuthenticatedUser result = authenticateGoogle(subject, email);

    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

    User user = userRepository.findByEmail(email).orElseThrow();

    assertThat(user.getId()).isEqualTo(result.userId());

    assertThat(user.getEmail()).isEqualTo(email);

    assertThat(user.getDisplayName()).isEqualTo(DISPLAY_NAME);

    assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(user.getEmailVerifiedAt()).isNotNull();

    assertThat(result.status()).isEqualTo(UserStatus.ACTIVE);

    assertThat(countUsers(email)).isEqualTo(1L);

    assertGoogleAccount(user.getId(), subject);

    assertThat(localCredentialRepository.existsById(user.getId())).isFalse();

    assertBusinessError(
        AuthErrorCode.LOGIN_FAILED,
        () -> localAuthenticationService.authenticate(new LoginRequest(email, RAW_PASSWORD)));
  }

  @Test
  @DisplayName("同一Google Subjectでは既存会員を使用し会員情報を更新しない")
  void authenticatesExistingGoogleUser() {

    String originalEmail = uniqueEmail();

    String changedEmail = uniqueEmail();

    String subject = uniqueSubject();

    AuthenticatedUser first = authenticateGoogle(subject, originalEmail);

    User before = userRepository.findById(first.userId()).orElseThrow();

    LocalDateTime originalVerifiedAt = before.getEmailVerifiedAt();

    GoogleIdentity changedIdentity = new GoogleIdentity(subject, changedEmail, "変更された表示名", NONCE);

    AuthenticatedUser second = googleAuthenticationTransactionService.authenticate(changedIdentity);

    assertThat(second).isEqualTo(first);

    User after = userRepository.findById(first.userId()).orElseThrow();

    assertThat(after.getEmail()).isEqualTo(originalEmail);

    assertThat(after.getDisplayName()).isEqualTo(DISPLAY_NAME);

    assertThat(after.getEmailVerifiedAt()).isEqualTo(originalVerifiedAt);

    assertThat(countUsers(originalEmail)).isEqualTo(1L);

    assertThat(countUsers(changedEmail)).isZero();

    assertGoogleAccount(first.userId(), subject);
  }

  @Test
  @DisplayName("既にGoogle連携済みのLocal会員は両方の認証方式を利用できる")
  void authenticatesPreviouslyLinkedLocalUser() {

    String email = uniqueEmail();

    String subject = uniqueSubject();

    Long userId = createLocalUser(email, UserStatus.ACTIVE);

    linkExistingUser(userId, subject);

    AuthenticatedUser googleResult = authenticateGoogle(subject, email);

    LocalAuthenticationResult localResult =
        localAuthenticationService.authenticate(new LoginRequest(email, RAW_PASSWORD));

    assertThat(googleResult.userId()).isEqualTo(userId);

    assertThat(localResult.userId()).isEqualTo(userId);

    assertThat(googleResult.displayName()).isEqualTo(LOCAL_DISPLAY_NAME);

    assertThat(countUsers(email)).isEqualTo(1L);

    assertGoogleAccount(userId, subject);

    assertThat(localCredentialRepository.existsById(userId)).isTrue();
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"ACTIVE", "PENDING"})
  @DisplayName("既存Local会員とのメール重複時は自動連携しない")
  void rejectsDuplicateLocalEmail(UserStatus status) {

    String email = uniqueEmail();

    String subject = uniqueSubject();

    Long existingUserId = createLocalUser(email, status);

    assertBusinessError(
        AuthErrorCode.EMAIL_ALREADY_EXISTS, () -> authenticateGoogle(subject, email));

    assertThat(countUsers(email)).isEqualTo(1L);

    User existing = userRepository.findByEmail(email).orElseThrow();

    assertThat(existing.getId()).isEqualTo(existingUserId);

    assertThat(existing.getStatus()).isEqualTo(status);

    assertThat(localCredentialRepository.existsById(existingUserId)).isTrue();

    assertThat(
            oauthAccountRepository.existsByUser_IdAndProvider(existingUserId, OAuthProvider.GOOGLE))
        .isFalse();

    assertThat(countAccounts(subject)).isZero();
  }

  @Test
  @DisplayName("別Google Subjectとのメール重複を拒否する")
  void rejectsDuplicateGoogleEmail() {

    String email = uniqueEmail();

    String originalSubject = uniqueSubject();

    String anotherSubject = uniqueSubject();

    AuthenticatedUser original = authenticateGoogle(originalSubject, email);

    assertBusinessError(
        AuthErrorCode.EMAIL_ALREADY_EXISTS, () -> authenticateGoogle(anotherSubject, email));

    assertThat(countUsers(email)).isEqualTo(1L);

    assertGoogleAccount(original.userId(), originalSubject);

    assertThat(countAccounts(anotherSubject)).isZero();
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"PENDING", "SUSPENDED"})
  @DisplayName("ACTIVE以外のGoogle会員は認証できない")
  void rejectsInactiveGoogleUser(UserStatus status) {

    String email = uniqueEmail();

    String subject = uniqueSubject();

    AuthenticatedUser registered = authenticateGoogle(subject, email);

    if (status == UserStatus.PENDING) {

      jdbcTemplate.update(
          """
          UPDATE users
          SET status = 'PENDING',
              email_verified_at = NULL
          WHERE id = ?
          """,
          registered.userId());

    } else {

      jdbcTemplate.update(
          """
          UPDATE users
          SET status = 'SUSPENDED'
          WHERE id = ?
          """,
          registered.userId());
    }

    assertBusinessError(
        AuthErrorCode.GOOGLE_LOGIN_FAILED, () -> authenticateGoogle(subject, email));

    assertThat(countUsers(email)).isEqualTo(1L);

    assertGoogleAccount(registered.userId(), subject);

    User existing = userRepository.findById(registered.userId()).orElseThrow();

    assertThat(existing.getStatus()).isEqualTo(status);
  }

  @Test
  @DisplayName("OAuthアカウント保存失敗時は会員INSERTもロールバックする")
  void rollsBackUserWhenOAuthAccountInsertFails() {

    String email = uniqueEmail();

    // provider_subjectのVARCHAR(255)制約に意図的に違反する。
    // 通常のID Token検証を通過しない値を、
    // DBロールバック検証のために直接渡す。
    String invalidSubject = "x".repeat(256);

    GoogleIdentity invalidIdentity = new GoogleIdentity(invalidSubject, email, DISPLAY_NAME, NONCE);

    assertThatThrownBy(() -> googleAuthenticationTransactionService.authenticate(invalidIdentity))
        .isInstanceOfSatisfying(
            DataIntegrityViolationException.class,
            exception ->
                assertThat(exception.getMostSpecificCause())
                    .isInstanceOfSatisfying(
                        SQLException.class,
                        sqlException -> assertThat(sqlException.getErrorCode()).isEqualTo(1406)));

    assertThat(userRepository.existsByEmail(email)).isFalse();

    assertThat(countUsers(email)).isZero();
  }

  @Test
  @DisplayName("同一Subjectの同時登録ではOAuthアカウントを重複作成しない")
  void preventsConcurrentDuplicateSubject() throws Exception {

    String firstEmail = uniqueEmail();

    String secondEmail = uniqueEmail();

    String subject = uniqueSubject();

    List<Attempt> results =
        race(
            () -> authenticateGoogle(subject, firstEmail).userId(),
            () -> authenticateGoogle(subject, secondEmail).userId(),
            List.of(firstEmail, secondEmail),
            List.of(subject));

    assertSingleSuccess(results, AuthErrorCode.GOOGLE_ACCOUNT_CONFLICT);

    Long winnerId = winnerId(results);

    assertThat(countUsers(firstEmail) + countUsers(secondEmail)).isEqualTo(1L);

    assertGoogleAccount(winnerId, subject);

    assertThat(localCredentialRepository.existsById(winnerId)).isFalse();
  }

  @Test
  @DisplayName("同一メールの同時登録では会員を重複作成しない")
  void preventsConcurrentDuplicateEmail() throws Exception {

    String email = uniqueEmail();

    String firstSubject = uniqueSubject();

    String secondSubject = uniqueSubject();

    List<Attempt> results =
        race(
            () -> authenticateGoogle(firstSubject, email).userId(),
            () -> authenticateGoogle(secondSubject, email).userId(),
            List.of(email),
            List.of(firstSubject, secondSubject));

    assertSingleSuccess(results, AuthErrorCode.EMAIL_ALREADY_EXISTS);

    Long winnerId = winnerId(results);

    assertThat(countUsers(email)).isEqualTo(1L);

    assertThat(countAccounts(firstSubject) + countAccounts(secondSubject)).isEqualTo(1L);

    assertThat(oauthAccountRepository.existsByUser_IdAndProvider(winnerId, OAuthProvider.GOOGLE))
        .isTrue();

    assertThat(localCredentialRepository.existsById(winnerId)).isFalse();
  }

  @Test
  @DisplayName("同一Subjectと同一メールの登録競合でも会員は1件のみとなる")
  void preventsConcurrentIdenticalRegistration() throws Exception {

    String email = uniqueEmail();

    String subject = uniqueSubject();

    List<Attempt> results =
        race(
            () -> authenticateGoogle(subject, email).userId(),
            () -> authenticateGoogle(subject, email).userId(),
            List.of(email),
            List.of(subject));

    assertSingleSuccess(results, AuthErrorCode.EMAIL_ALREADY_EXISTS);

    assertThat(countUsers(email)).isEqualTo(1L);

    assertGoogleAccount(winnerId(results), subject);
  }

  @Test
  @DisplayName("Local登録とGoogle登録の競合でも認証方式を自動統合しない")
  void preventsConcurrentLocalAndGoogleRegistration() throws Exception {

    String email = uniqueEmail();

    String subject = uniqueSubject();

    List<Attempt> results =
        race(
            () ->
                signupTransactionService
                    .signup(new SignupRequest(email, RAW_PASSWORD, LOCAL_DISPLAY_NAME))
                    .userId(),
            () -> authenticateGoogle(subject, email).userId(),
            List.of(email),
            List.of(subject));

    assertSingleSuccess(results, AuthErrorCode.EMAIL_ALREADY_EXISTS);

    Long winnerId = winnerId(results);

    User user = userRepository.findByEmail(email).orElseThrow();

    assertThat(user.getId()).isEqualTo(winnerId);

    assertThat(countUsers(email)).isEqualTo(1L);

    boolean hasLocalCredential = localCredentialRepository.existsById(winnerId);

    boolean hasGoogleAccount =
        oauthAccountRepository.existsByUser_IdAndProvider(winnerId, OAuthProvider.GOOGLE);

    assertThat(hasLocalCredential ^ hasGoogleAccount).isTrue();

    if (hasLocalCredential) {

      assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

      assertThat(user.getEmailVerifiedAt()).isNull();

      assertThat(countAccounts(subject)).isZero();

    } else {

      assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);

      assertThat(user.getEmailVerifiedAt()).isNotNull();

      assertGoogleAccount(winnerId, subject);
    }
  }

  @Test
  @DisplayName("既存DBトランザクション内からGoogle認証を実行できない")
  void rejectsAuthenticationInsideExistingTransaction() {

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.executeWithoutResult(
        status -> {
          assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();

          assertThatThrownBy(
                  () -> googleAuthenticationService.authenticate(CREDENTIAL, "A".repeat(43)))
              .isInstanceOf(IllegalTransactionStateException.class);
        });

    verifyNoInteractions(googleIdTokenVerifier);
  }

  @Test
  @DisplayName("検証済みIdentityと実Redis Challengeから会員を登録し再利用を拒否する")
  void authenticatesWithActualChallengeAndDatabase() {

    String email = uniqueEmail();

    String subject = uniqueSubject();

    GoogleChallenge challenge = issueTrackedChallenge();

    String challengeId = challenge.cookie().getValue();

    GoogleIdentity identity = new GoogleIdentity(subject, email, DISPLAY_NAME, challenge.nonce());

    when(googleIdTokenVerifier.verify(CREDENTIAL))
        .thenAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

              return identity;
            });

    AuthenticatedUser result = googleAuthenticationService.authenticate(CREDENTIAL, challengeId);

    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

    assertThat(countUsers(email)).isEqualTo(1L);

    assertGoogleAccount(result.userId(), subject);

    assertThat(redisTemplate.hasKey(challengeKey(challengeId))).isFalse();

    assertBusinessError(
        AuthErrorCode.GOOGLE_CHALLENGE_INVALID,
        () -> googleAuthenticationService.authenticate(CREDENTIAL, challengeId));

    assertThat(countUsers(email)).isEqualTo(1L);

    assertGoogleAccount(result.userId(), subject);
  }

  @Test
  @DisplayName("DB会員認証失敗後も消費済みChallengeを復元しない")
  void doesNotRestoreChallengeAfterAccountFailure() {

    String email = uniqueEmail();

    String subject = uniqueSubject();

    Long localUserId = createLocalUser(email, UserStatus.ACTIVE);

    GoogleChallenge challenge = issueTrackedChallenge();

    String challengeId = challenge.cookie().getValue();

    GoogleIdentity identity = new GoogleIdentity(subject, email, DISPLAY_NAME, challenge.nonce());

    when(googleIdTokenVerifier.verify(CREDENTIAL)).thenReturn(identity);

    assertBusinessError(
        AuthErrorCode.EMAIL_ALREADY_EXISTS,
        () -> googleAuthenticationService.authenticate(CREDENTIAL, challengeId));

    assertThat(redisTemplate.hasKey(challengeKey(challengeId))).isFalse();

    assertBusinessError(
        AuthErrorCode.GOOGLE_CHALLENGE_INVALID,
        () -> googleAuthenticationService.authenticate(CREDENTIAL, challengeId));

    assertThat(countUsers(email)).isEqualTo(1L);

    assertThat(countAccounts(subject)).isZero();

    assertThat(localCredentialRepository.existsById(localUserId)).isTrue();
  }

  private AuthenticatedUser authenticateGoogle(String subject, String email) {

    return googleAuthenticationTransactionService.authenticate(
        new GoogleIdentity(subject, email, DISPLAY_NAME, NONCE));
  }

  private Long createLocalUser(String email, UserStatus status) {

    SignupTransactionResult result =
        signupTransactionService.signup(new SignupRequest(email, RAW_PASSWORD, LOCAL_DISPLAY_NAME));

    if (status == UserStatus.ACTIVE) {

      TransactionTemplate transaction = new TransactionTemplate(transactionManager);

      transaction.executeWithoutResult(
          transactionStatus -> {
            User user = userRepository.findById(result.userId()).orElseThrow();

            user.verifyEmail(LocalDateTime.now(java.time.ZoneOffset.UTC));
          });
    }

    return result.userId();
  }

  private void linkExistingUser(Long userId, String subject) {

    // 将来の手動連携APIではなく、
    // 連携済み会員のテストデータを作成する。
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.executeWithoutResult(
        status -> {
          User user = userRepository.findById(userId).orElseThrow();

          oauthAccountRepository.saveAndFlush(
              OAuthAccount.create(user, OAuthProvider.GOOGLE, subject));
        });
  }

  private GoogleChallenge issueTrackedChallenge() {

    GoogleChallenge challenge = googleChallengeService.issue();

    challengeKeys.add(challengeKey(challenge.cookie().getValue()));

    return challenge;
  }

  private String challengeKey(String challengeId) {

    return CHALLENGE_KEY_PREFIX + googleChallengeSecrets.hash(challengeId);
  }

  private String uniqueEmail() {

    String email = "google-integration-" + UUID.randomUUID() + "@gmail.com";

    fixtureEmails.add(email);

    return email;
  }

  private static String uniqueSubject() {

    return "google-subject-" + UUID.randomUUID();
  }

  private long countUsers(String email) {

    return Objects.requireNonNull(
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email));
  }

  private long countAccounts(String subject) {

    return Objects.requireNonNull(
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM oauth_accounts
            WHERE provider = 'GOOGLE'
              AND provider_subject = ?
            """,
            Long.class,
            subject));
  }

  private void assertGoogleAccount(Long userId, String subject) {

    assertThat(countAccounts(subject)).isEqualTo(1L);

    assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT user_id
                FROM oauth_accounts
                WHERE provider = 'GOOGLE'
                  AND provider_subject = ?
                """,
                Long.class,
                subject))
        .isEqualTo(userId);

    assertThat(oauthAccountRepository.existsByUser_IdAndProvider(userId, OAuthProvider.GOOGLE))
        .isTrue();
  }

  private List<Attempt> race(
      Supplier<Long> firstAction,
      Supplier<Long> secondAction,
      List<String> emails,
      List<String> subjects)
      throws Exception {

    ExecutorService executor = Executors.newFixedThreadPool(2);

    CountDownLatch ready = new CountDownLatch(2);

    CountDownLatch start = new CountDownLatch(1);

    try {

      Future<Attempt> first =
          executor.submit(() -> runRaceAttempt(firstAction, emails, subjects, ready, start));

      Future<Attempt> second =
          executor.submit(() -> runRaceAttempt(secondAction, emails, subjects, ready, start));

      assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      return List.of(first.get(25, TimeUnit.SECONDS), second.get(25, TimeUnit.SECONDS));

    } finally {

      start.countDown();

      executor.shutdownNow();

      assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
  }

  private Attempt runRaceAttempt(
      Supplier<Long> action,
      List<String> emails,
      List<String> subjects,
      CountDownLatch ready,
      CountDownLatch start) {

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

    transaction.setTimeout(30);

    try {

      Long userId =
          transaction.execute(
              status -> {

                // 両トランザクションで登録前のSnapshotを確定する。
                for (String subject : subjects) {

                  assertThat(
                          oauthAccountRepository.existsByProviderAndProviderSubject(
                              OAuthProvider.GOOGLE, subject))
                      .isFalse();
                }

                for (String email : emails) {

                  assertThat(userRepository.existsByEmail(email)).isFalse();
                }

                ready.countDown();

                awaitStart(start);

                return action.get();
              });

      return new Attempt(Objects.requireNonNull(userId), null);

    } catch (BusinessException exception) {

      // ロールバックが完了した後に結果を記録する。
      return new Attempt(null, exception.getErrorCode());
    }
  }

  private static void awaitStart(CountDownLatch start) {

    try {

      if (!start.await(15, TimeUnit.SECONDS)) {

        throw new IllegalStateException("Concurrent registration start timed out.");
      }

    } catch (InterruptedException exception) {

      Thread.currentThread().interrupt();

      throw new IllegalStateException("Concurrent registration interrupted.", exception);
    }
  }

  private static void assertSingleSuccess(List<Attempt> results, AuthErrorCode expectedFailure) {

    assertThat(results)
        .hasSize(2)
        .extracting(Attempt::error)
        .containsExactlyInAnyOrder(null, expectedFailure);

    assertThat(results).filteredOn(result -> result.userId() != null).hasSize(1);

    assertThat(results).filteredOn(result -> result.userId() == null).hasSize(1);
  }

  private static Long winnerId(List<Attempt> results) {

    return results.stream().map(Attempt::userId).filter(Objects::nonNull).findFirst().orElseThrow();
  }

  private static void assertBusinessError(AuthErrorCode expected, ThrowingCallable action) {

    assertThatThrownBy(action)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expected);

              assertThat(exception.getCause()).isNull();
            });
  }

  private record Attempt(Long userId, ErrorCode error) {}
}
