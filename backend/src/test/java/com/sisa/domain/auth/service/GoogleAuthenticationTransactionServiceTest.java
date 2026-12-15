package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.entity.OAuthAccount;
import com.sisa.domain.auth.entity.OAuthProvider;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleIdentity;
import com.sisa.domain.auth.repository.OAuthAccountRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

@DisplayName("Google会員認証トランザクション単体テスト")
class GoogleAuthenticationTransactionServiceTest {

  private static final Long USER_ID = 100L;

  private static final String SUBJECT = "google-subject-001";

  private static final String EMAIL = "google-user@gmail.com";

  private static final String DISPLAY_NAME = "Googleユーザー";

  private static final String NONCE = "A".repeat(43);

  private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");

  private static final LocalDateTime VERIFIED_AT = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private static final GoogleIdentity IDENTITY =
      new GoogleIdentity(SUBJECT, EMAIL, DISPLAY_NAME, NONCE);

  private UserRepository userRepository;

  private OAuthAccountRepository oauthAccountRepository;

  private GoogleAuthenticationTransactionService service;

  @BeforeEach
  void setUp() {

    userRepository = mock(UserRepository.class);

    oauthAccountRepository = mock(OAuthAccountRepository.class);

    service =
        new GoogleAuthenticationTransactionService(userRepository, oauthAccountRepository, CLOCK);
  }

  @Test
  @DisplayName("新規Google会員とOAuthアカウントを保存する")
  void registersNewGoogleUser() {

    prepareNewUser();

    AuthenticatedUser result = service.authenticate(IDENTITY);

    ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);

    ArgumentCaptor<OAuthAccount> accountCaptor = ArgumentCaptor.forClass(OAuthAccount.class);

    InOrder order = inOrder(oauthAccountRepository, userRepository);

    order
        .verify(oauthAccountRepository)
        .findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT);

    order.verify(userRepository).existsByEmail(EMAIL);

    order.verify(userRepository).saveAndFlush(userCaptor.capture());

    order.verify(oauthAccountRepository).saveAndFlush(accountCaptor.capture());

    User user = userCaptor.getValue();

    OAuthAccount account = accountCaptor.getValue();

    assertThat(user.getId()).isEqualTo(USER_ID);

    assertThat(user.getEmail()).isEqualTo(EMAIL);

    assertThat(user.getDisplayName()).isEqualTo(DISPLAY_NAME);

    assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(user.getEmailVerifiedAt()).isEqualTo(VERIFIED_AT);

    assertThat(account.getUser()).isSameAs(user);

    assertThat(account.getProvider()).isEqualTo(OAuthProvider.GOOGLE);

    assertThat(account.getProviderSubject()).isEqualTo(SUBJECT);

    assertThat(result)
        .isEqualTo(new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE));

    verifyNoMoreInteractions(userRepository, oauthAccountRepository);
  }

  @Test
  @DisplayName("既存Google会員のメールアドレスと表示名を自動更新しない")
  void authenticatesExistingGoogleUser() {

    User existingUser = User.createVerified("existing@gmail.com", "既存会員", VERIFIED_AT.minusDays(1));

    ReflectionTestUtils.setField(existingUser, "id", USER_ID);

    prepareExistingUser(existingUser);

    AuthenticatedUser result = service.authenticate(IDENTITY);

    assertThat(result.userId()).isEqualTo(USER_ID);

    assertThat(result.email()).isEqualTo("existing@gmail.com");

    assertThat(result.displayName()).isEqualTo("既存会員");

    assertThat(existingUser.getEmailVerifiedAt()).isEqualTo(VERIFIED_AT.minusDays(1));

    verify(oauthAccountRepository).findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT);

    verifyNoInteractions(userRepository);

    verifyNoMoreInteractions(oauthAccountRepository);
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"PENDING", "SUSPENDED"})
  @DisplayName("ACTIVE以外の既存Google会員を拒否する")
  void rejectsInactiveUser(UserStatus status) {

    User user = User.createVerified(EMAIL, DISPLAY_NAME, VERIFIED_AT);

    ReflectionTestUtils.setField(user, "id", USER_ID);

    ReflectionTestUtils.setField(user, "status", status);

    prepareExistingUser(user);

    assertBusinessError(AuthErrorCode.GOOGLE_LOGIN_FAILED);

    verifyNoInteractions(userRepository);

    verify(oauthAccountRepository).findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT);

    verifyNoMoreInteractions(oauthAccountRepository);
  }

  @Test
  @DisplayName("メール認証日時が存在しない既存会員を拒否する")
  void rejectsUnverifiedUser() {

    User user = User.createVerified(EMAIL, DISPLAY_NAME, VERIFIED_AT);

    ReflectionTestUtils.setField(user, "id", USER_ID);

    ReflectionTestUtils.setField(user, "emailVerifiedAt", null);

    prepareExistingUser(user);

    assertBusinessError(AuthErrorCode.GOOGLE_LOGIN_FAILED);

    verifyNoInteractions(userRepository);
  }

  @Test
  @DisplayName("メールアドレスが重複する既存会員へ自動連携しない")
  void rejectsExistingEmail() {

    when(oauthAccountRepository.findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT))
        .thenReturn(Optional.empty());

    when(userRepository.existsByEmail(EMAIL)).thenReturn(true);

    assertBusinessError(AuthErrorCode.EMAIL_ALREADY_EXISTS);

    verify(oauthAccountRepository).findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT);

    verify(userRepository).existsByEmail(EMAIL);

    verifyNoMoreInteractions(userRepository, oauthAccountRepository);
  }

  @ParameterizedTest
  @ValueSource(strings = {"uk_users_email", "users.uk_users_email"})
  @DisplayName("会員保存時のメール重複制約違反を409に変換する")
  void rejectsConcurrentDuplicateEmail(String constraintName) {

    prepareNewUser();

    // MockitoのStubbingを入れ子にしないよう、
    // 例外オブジェクトを事前に生成する。
    DataIntegrityViolationException failure = constraintFailure(1062, constraintName);

    when(userRepository.saveAndFlush(any(User.class))).thenThrow(failure);

    assertBusinessError(AuthErrorCode.EMAIL_ALREADY_EXISTS);

    verify(oauthAccountRepository).findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT);

    verifyNoMoreInteractions(oauthAccountRepository);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "uk_oauth_accounts_provider_subject",
        "oauth_accounts.uk_oauth_accounts_provider_subject"
      })
  @DisplayName("同一Google Subjectの登録競合を409に変換する")
  void rejectsConcurrentDuplicateSubject(String constraintName) {

    prepareNewUser();

    // MockitoのStubbingを入れ子にしないよう、
    // 例外オブジェクトを事前に生成する。
    DataIntegrityViolationException failure = constraintFailure(1062, constraintName);

    when(oauthAccountRepository.saveAndFlush(any(OAuthAccount.class))).thenThrow(failure);

    assertBusinessError(AuthErrorCode.GOOGLE_ACCOUNT_CONFLICT);

    verify(userRepository).saveAndFlush(any(User.class));

    verify(oauthAccountRepository).saveAndFlush(any(OAuthAccount.class));
  }

  @Test
  @DisplayName("メール重複以外の会員制約違反を隠蔽しない")
  void propagatesUnrelatedUserConstraintFailure() {

    prepareNewUser();

    DataIntegrityViolationException failure = constraintFailure(1062, "other_constraint");

    when(userRepository.saveAndFlush(any(User.class))).thenThrow(failure);

    assertThatThrownBy(() -> service.authenticate(IDENTITY)).isSameAs(failure);
  }

  @Test
  @DisplayName("重複Key以外のMySQLエラーをメール重複に変換しない")
  void propagatesNonDuplicateMysqlError() {

    prepareNewUser();

    DataIntegrityViolationException failure = constraintFailure(1452, "uk_users_email");

    when(userRepository.saveAndFlush(any(User.class))).thenThrow(failure);

    assertThatThrownBy(() -> service.authenticate(IDENTITY)).isSameAs(failure);
  }

  @Test
  @DisplayName("制約名が不明なエラーを登録競合に変換しない")
  void propagatesUnknownConstraint() {

    prepareNewUser();

    DataIntegrityViolationException failure = constraintFailure(1062, null);

    when(oauthAccountRepository.saveAndFlush(any(OAuthAccount.class))).thenThrow(failure);

    assertThatThrownBy(() -> service.authenticate(IDENTITY)).isSameAs(failure);
  }

  @Test
  @DisplayName("予期しないOAuthアカウント保存エラーを伝播する")
  void propagatesOAuthAccountFailure() {

    prepareNewUser();

    DataIntegrityViolationException failure =
        new DataIntegrityViolationException("Simulated persistence failure.");

    when(oauthAccountRepository.saveAndFlush(any(OAuthAccount.class))).thenThrow(failure);

    assertThatThrownBy(() -> service.authenticate(IDENTITY)).isSameAs(failure);
  }

  @Test
  @DisplayName("会員検索時のDB障害では新規登録を行わない")
  void propagatesLookupFailure() {

    IllegalStateException failure = new IllegalStateException("Simulated database lookup failure.");

    when(oauthAccountRepository.findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT))
        .thenThrow(failure);

    assertThatThrownBy(() -> service.authenticate(IDENTITY)).isSameAs(failure);

    verifyNoInteractions(userRepository);
  }

  @Test
  @DisplayName("検証済みIdentityが存在しない場合はDBにアクセスしない")
  void rejectsNullIdentity() {

    assertThatThrownBy(() -> service.authenticate(null)).isInstanceOf(NullPointerException.class);

    verifyNoInteractions(userRepository, oauthAccountRepository);
  }

  private void prepareNewUser() {

    when(oauthAccountRepository.findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT))
        .thenReturn(Optional.empty());

    when(userRepository.existsByEmail(EMAIL)).thenReturn(false);

    when(userRepository.saveAndFlush(any(User.class)))
        .thenAnswer(
            invocation -> {
              User user = invocation.getArgument(0);

              ReflectionTestUtils.setField(user, "id", USER_ID);

              return user;
            });
  }

  private void prepareExistingUser(User user) {

    OAuthAccount account = OAuthAccount.create(user, OAuthProvider.GOOGLE, SUBJECT);

    when(oauthAccountRepository.findByProviderAndProviderSubject(OAuthProvider.GOOGLE, SUBJECT))
        .thenReturn(Optional.of(account));
  }

  private void assertBusinessError(AuthErrorCode expected) {

    assertThatThrownBy(() -> service.authenticate(IDENTITY))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expected);

              assertThat(exception.getCause()).isNull();
            });
  }

  private static DataIntegrityViolationException constraintFailure(
      int errorCode, String constraintName) {

    ConstraintViolationException violation = mock(ConstraintViolationException.class);

    when(violation.getErrorCode()).thenReturn(errorCode);

    when(violation.getConstraintName()).thenReturn(constraintName);

    return new DataIntegrityViolationException(
        "Simulated database constraint violation.", violation);
  }
}
