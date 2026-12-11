package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.request.VerifyEmailRequest;
import com.sisa.domain.auth.dto.response.VerifyEmailResponse;
import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.auth.verification.VerificationResult;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@DisplayName("メールアドレス認証トランザクションサービス単体テスト")
class EmailVerificationTransactionServiceTest {

  private static final Long USER_ID = 1L;
  private static final String EMAIL = "user@example.com";
  private static final String DISPLAY_NAME = "テストユーザー";
  private static final String RAW_PASSWORD = " TestPassword123! ";
  private static final String PASSWORD_HASH = "{bcrypt}test-hash";
  private static final String CODE = "012345";

  @Mock private UserRepository userRepository;

  @Mock private LocalCredentialRepository localCredentialRepository;

  @Mock private PasswordEncoder passwordEncoder;

  @Mock private EmailVerificationService emailVerificationService;

  @InjectMocks private EmailVerificationTransactionService verificationTransactionService;

  @Test
  @DisplayName("正しいパスワードと認証コードで会員をACTIVEに変更する")
  void verifiesEmailSuccessfully() {

    User user = createPendingUser();

    mockValidCredentials(user);

    when(emailVerificationService.verifyCode(USER_ID, CODE)).thenReturn(VerificationResult.SUCCESS);

    VerifyEmailResponse response = verificationTransactionService.verifyEmail(createRequest());

    assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
    assertThat(user.getEmailVerifiedAt()).isNotNull();

    assertThat(response.userId()).isEqualTo(USER_ID);
    assertThat(response.email()).isEqualTo(EMAIL);
    assertThat(response.status()).isEqualTo(UserStatus.ACTIVE);
    assertThat(response.emailVerifiedAt()).isEqualTo(user.getEmailVerifiedAt());

    InOrder order =
        inOrder(
            userRepository, localCredentialRepository, passwordEncoder, emailVerificationService);

    order.verify(userRepository).findByEmailForUpdate(EMAIL);
    order.verify(localCredentialRepository).findById(USER_ID);
    order.verify(passwordEncoder).matches(RAW_PASSWORD, PASSWORD_HASH);
    order.verify(emailVerificationService).verifyCode(USER_ID, CODE);

    order.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName("存在しない会員の認証を拒否する")
  void rejectsUnknownUser() {

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.empty());

    assertBusinessError(AuthErrorCode.EMAIL_VERIFICATION_FAILED);

    verifyNoInteractions(localCredentialRepository, passwordEncoder, emailVerificationService);
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"ACTIVE", "SUSPENDED"})
  @DisplayName("PENDING以外の会員の認証を拒否する")
  void rejectsNonPendingUser(UserStatus status) {

    User user = createPendingUser();

    ReflectionTestUtils.setField(user, "status", status);

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    assertBusinessError(AuthErrorCode.EMAIL_VERIFICATION_FAILED);

    assertThat(user.getStatus()).isEqualTo(status);

    verifyNoInteractions(localCredentialRepository, passwordEncoder, emailVerificationService);
  }

  @Test
  @DisplayName("ローカル認証情報が存在しない場合は認証を拒否する")
  void rejectsMissingLocalCredential() {

    User user = createPendingUser();

    when(userRepository.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));

    when(localCredentialRepository.findById(USER_ID)).thenReturn(Optional.empty());

    assertBusinessError(AuthErrorCode.EMAIL_VERIFICATION_FAILED);

    assertPendingUser(user);

    verifyNoInteractions(passwordEncoder, emailVerificationService);
  }

  @Test
  @DisplayName("パスワードが一致しない場合は認証コードを検証しない")
  void rejectsIncorrectPasswordWithoutVerifyingCode() {

    User user = createPendingUser();

    mockPendingUserAndCredential(user);

    when(passwordEncoder.matches(RAW_PASSWORD, PASSWORD_HASH)).thenReturn(false);

    assertBusinessError(AuthErrorCode.EMAIL_VERIFICATION_FAILED);

    assertPendingUser(user);

    verifyNoInteractions(emailVerificationService);
  }

  @ParameterizedTest
  @CsvSource({
    "INVALID_CODE, VERIFICATION_CODE_INVALID",
    "EXPIRED_OR_NOT_FOUND, VERIFICATION_CODE_EXPIRED",
    "ATTEMPTS_EXCEEDED, VERIFICATION_ATTEMPTS_EXCEEDED"
  })
  @DisplayName("認証コードの検証結果に対応するエラーを返す")
  void rejectsInvalidVerificationResult(VerificationResult result, AuthErrorCode expectedError) {

    User user = createPendingUser();

    mockValidCredentials(user);

    when(emailVerificationService.verifyCode(USER_ID, CODE)).thenReturn(result);

    assertBusinessError(expectedError);

    assertPendingUser(user);
  }

  @ParameterizedTest
  @MethodSource("redisInfrastructureFailures")
  @DisplayName("Redis障害時には会員を有効化しない")
  void rejectsVerificationWhenRedisFails(RuntimeException failure) {

    User user = createPendingUser();

    mockValidCredentials(user);

    when(emailVerificationService.verifyCode(USER_ID, CODE)).thenThrow(failure);

    assertBusinessError(AuthErrorCode.VERIFICATION_UNAVAILABLE);

    assertPendingUser(user);
  }

  @Test
  @DisplayName("予期しない認証処理の例外をそのまま送出する")
  void propagatesUnexpectedVerificationFailure() {

    User user = createPendingUser();

    mockValidCredentials(user);

    IllegalStateException failure = new IllegalStateException("Unexpected verification failure.");

    when(emailVerificationService.verifyCode(USER_ID, CODE)).thenThrow(failure);

    assertThatThrownBy(() -> verificationTransactionService.verifyEmail(createRequest()))
        .isSameAs(failure);

    assertPendingUser(user);
  }

  @Test
  @DisplayName("会員の取得に失敗した場合はRedisにアクセスしない")
  void doesNotAccessRedisWhenDatabaseLookupFails() {

    DataIntegrityViolationException failure =
        new DataIntegrityViolationException("Database lookup failed.");

    when(userRepository.findByEmailForUpdate(EMAIL)).thenThrow(failure);

    assertThatThrownBy(() -> verificationTransactionService.verifyEmail(createRequest()))
        .isSameAs(failure);

    verifyNoInteractions(localCredentialRepository, passwordEncoder, emailVerificationService);
  }

  private User createPendingUser() {

    User user = User.createPending(EMAIL, DISPLAY_NAME);

    ReflectionTestUtils.setField(user, "id", USER_ID);

    return user;
  }

  private VerifyEmailRequest createRequest() {

    return new VerifyEmailRequest("  USER@EXAMPLE.COM  ", RAW_PASSWORD, CODE);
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

    assertThatThrownBy(() -> verificationTransactionService.verifyEmail(createRequest()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expectedError));
  }

  private void assertPendingUser(User user) {

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);
    assertThat(user.getEmailVerifiedAt()).isNull();
  }

  private static Stream<RuntimeException> redisInfrastructureFailures() {

    return Stream.of(
        new RedisConnectionFailureException("Redis connection failed."),
        new QueryTimeoutException("Redis command timed out."));
  }
}
