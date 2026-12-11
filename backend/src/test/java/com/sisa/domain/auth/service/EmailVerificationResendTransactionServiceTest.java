package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@DisplayName("メール認証コード再発行トランザクションテスト")
class EmailVerificationResendTransactionServiceTest {

  private static final long USER_ID = 42L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String RAW_PASSWORD = " TestPassword123! ";

  private static final String PASSWORD_HASH = "{bcrypt}test-hash";

  private static final String CODE = "012345";

  @Mock private UserRepository userRepository;

  @Mock private LocalCredentialRepository localCredentialRepository;

  @Mock private PasswordEncoder passwordEncoder;

  @Mock private EmailVerificationService emailVerificationService;

  @InjectMocks private EmailVerificationResendTransactionService resendTransactionService;

  @Test
  @DisplayName("正しいパスワードで認証コードを再発行できる")
  void resendsVerificationCodeSuccessfully() {

    User user = createPendingUser();

    mockValidCredentials(user);

    when(emailVerificationService.resendCode(USER_ID)).thenReturn(CODE);

    ResendVerificationTransactionResult result =
        resendTransactionService.resendVerificationCode("  USER@EXAMPLE.COM  ", RAW_PASSWORD);

    assertThat(result.userId()).isEqualTo(USER_ID);

    assertThat(result.email()).isEqualTo(EMAIL);

    assertThat(result.status()).isEqualTo(UserStatus.PENDING);

    assertThat(result.verificationCode()).isEqualTo(CODE);

    assertPendingUser(user);

    InOrder order =
        inOrder(
            userRepository, localCredentialRepository, passwordEncoder, emailVerificationService);

    order.verify(userRepository).findByEmailForUpdate(EMAIL);

    order.verify(localCredentialRepository).findById(USER_ID);

    order.verify(passwordEncoder).matches(RAW_PASSWORD, PASSWORD_HASH);

    order.verify(emailVerificationService).resendCode(USER_ID);

    order.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName("存在しない会員の再発行を拒否する")
  void rejectsUnknownUser() {

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.empty());

    assertBusinessError(AuthErrorCode.VERIFICATION_RESEND_FAILED);

    verifyNoInteractions(localCredentialRepository, passwordEncoder, emailVerificationService);
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"ACTIVE", "SUSPENDED"})
  @DisplayName("PENDING以外の会員の再発行を拒否する")
  void rejectsNonPendingUser(UserStatus status) {

    User user = createPendingUser();

    ReflectionTestUtils.setField(user, "status", status);

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    assertBusinessError(AuthErrorCode.VERIFICATION_RESEND_FAILED);

    assertThat(user.getStatus()).isEqualTo(status);

    verifyNoInteractions(localCredentialRepository, passwordEncoder, emailVerificationService);
  }

  @Test
  @DisplayName("ローカル認証情報が存在しない場合は再発行を拒否する")
  void rejectsMissingLocalCredential() {

    User user = createPendingUser();

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    when(localCredentialRepository.findById(USER_ID)).thenReturn(Optional.empty());

    assertBusinessError(AuthErrorCode.VERIFICATION_RESEND_FAILED);

    assertPendingUser(user);

    verifyNoInteractions(passwordEncoder, emailVerificationService);
  }

  @Test
  @DisplayName("パスワードが一致しない場合はRedisにアクセスしない")
  void rejectsIncorrectPassword() {

    User user = createPendingUser();

    mockPendingUserAndCredential(user);

    when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(false);

    assertBusinessError(AuthErrorCode.VERIFICATION_RESEND_FAILED);

    assertPendingUser(user);

    verifyNoInteractions(emailVerificationService);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {
        "VERIFICATION_RESEND_COOLDOWN",
        "VERIFICATION_RESEND_LIMIT_EXCEEDED",
        "VERIFICATION_UNAVAILABLE"
      })
  @DisplayName("再発行サービスのビジネス例外をそのまま送出する")
  void propagatesResendBusinessException(AuthErrorCode expectedError) {

    User user = createPendingUser();

    mockValidCredentials(user);

    BusinessException failure = new BusinessException(expectedError);

    when(emailVerificationService.resendCode(USER_ID)).thenThrow(failure);

    assertThatThrownBy(() -> resendTransactionService.resendVerificationCode(EMAIL, RAW_PASSWORD))
        .isSameAs(failure);

    assertPendingUser(user);
  }

  @Test
  @DisplayName("予期しない再発行処理の例外をそのまま送出する")
  void propagatesUnexpectedResendFailure() {

    User user = createPendingUser();

    mockValidCredentials(user);

    IllegalStateException failure = new IllegalStateException("Unexpected resend failure.");

    when(emailVerificationService.resendCode(USER_ID)).thenThrow(failure);

    assertThatThrownBy(() -> resendTransactionService.resendVerificationCode(EMAIL, RAW_PASSWORD))
        .isSameAs(failure);

    assertPendingUser(user);
  }

  @Test
  @DisplayName("会員取得に失敗した場合はRedisにアクセスしない")
  void doesNotAccessRedisWhenDatabaseLookupFails() {

    DataIntegrityViolationException failure =
        new DataIntegrityViolationException("Database lookup failed.");

    when(userRepository.findByEmailForUpdate(EMAIL)).thenThrow(failure);

    assertThatThrownBy(() -> resendTransactionService.resendVerificationCode(EMAIL, RAW_PASSWORD))
        .isSameAs(failure);

    verifyNoInteractions(localCredentialRepository, passwordEncoder, emailVerificationService);
  }

  @Test
  @DisplayName("再発行結果の文字列表現に認証コードを出力しない")
  void hidesVerificationCodeInToString() {

    ResendVerificationTransactionResult result =
        new ResendVerificationTransactionResult(USER_ID, EMAIL, UserStatus.PENDING, CODE);

    assertThat(result.toString())
        .isEqualTo("ResendVerificationTransactionResult[REDACTED]")
        .doesNotContain(CODE, EMAIL);
  }

  private User createPendingUser() {

    User user = User.createPending(EMAIL, DISPLAY_NAME);

    ReflectionTestUtils.setField(user, "id", USER_ID);

    return user;
  }

  private void mockPendingUserAndCredential(User user) {

    LocalCredential credential = LocalCredential.create(user, PASSWORD_HASH);

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    when(localCredentialRepository.findById(USER_ID)).thenReturn(Optional.of(credential));
  }

  private void mockValidCredentials(User user) {

    mockPendingUserAndCredential(user);

    when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(true);
  }

  private void assertBusinessError(AuthErrorCode expectedError) {

    assertThatThrownBy(() -> resendTransactionService.resendVerificationCode(EMAIL, RAW_PASSWORD))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expectedError));
  }

  private void assertPendingUser(User user) {

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

    assertThat(user.getEmailVerifiedAt()).isNull();
  }
}
