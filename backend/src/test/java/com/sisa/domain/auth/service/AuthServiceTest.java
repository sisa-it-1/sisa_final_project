package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.mail.error.MailErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;

@ExtendWith(MockitoExtension.class)
@DisplayName("会員登録サービス単体テスト")
class AuthServiceTest {

  private static final Long USER_ID = 42L;
  private static final String EMAIL = "user@example.com";
  private static final String RAW_PASSWORD = "TestPassword123!";
  private static final String DISPLAY_NAME = "テストユーザー";
  private static final String VERIFICATION_CODE = "012345";

  @Mock private SignupTransactionService signupTransactionService;

  @Mock private EmailVerificationService emailVerificationService;

  @Mock private VerificationMailService verificationMailService;

  @Mock private EmailVerificationTransactionService emailVerificationTransactionService;

  @InjectMocks private AuthService authService;

  @Test
  @DisplayName("会員登録後に認証コードを発行してメールを送信する")
  void signsUpAndSendsVerificationEmail() {

    SignupRequest request = new SignupRequest("  USER@EXAMPLE.COM  ", RAW_PASSWORD, "  テストユーザー  ");

    mockSuccessfulSignup(request);

    mockSuccessfulCodeIssuance();

    SignupResponse response = authService.signup(request);

    assertSignupResponse(response, VerificationDeliveryStatus.SENT);

    InOrder order =
        inOrder(signupTransactionService, emailVerificationService, verificationMailService);

    order.verify(signupTransactionService).signup(request);

    order.verify(emailVerificationService).issueCode(USER_ID);

    order.verify(verificationMailService).sendVerificationCode(EMAIL, VERIFICATION_CODE);

    order.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName("会員登録に失敗した場合は認証コード発行とメール送信を行わない")
  void doesNotIssueCodeOrSendEmailWhenSignupFails() {

    SignupRequest request = createSignupRequest();

    BusinessException failure = new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);

    when(signupTransactionService.signup(request)).thenThrow(failure);

    assertThatThrownBy(() -> authService.signup(request)).isSameAs(failure);

    verify(signupTransactionService).signup(request);

    verifyNoInteractions(emailVerificationService, verificationMailService);
  }

  @Test
  @DisplayName("データベース保存に失敗した場合は外部システムにアクセスしない")
  void doesNotAccessExternalSystemsWhenDatabaseFails() {

    SignupRequest request = createSignupRequest();

    DataIntegrityViolationException failure =
        new DataIntegrityViolationException("Database persistence failed.");

    when(signupTransactionService.signup(request)).thenThrow(failure);

    assertThatThrownBy(() -> authService.signup(request)).isSameAs(failure);

    verifyNoInteractions(emailVerificationService, verificationMailService);
  }

  @Test
  @DisplayName("Redis接続に失敗した場合はメールを送信せずNOT_SENTを返す")
  void returnsNotSentWhenRedisConnectionFails() {

    SignupRequest request = createSignupRequest();

    mockSuccessfulSignup(request);

    when(emailVerificationService.issueCode(USER_ID))
        .thenThrow(new RedisConnectionFailureException("Redis connection failed."));

    SignupResponse response = authService.signup(request);

    assertSignupResponse(response, VerificationDeliveryStatus.NOT_SENT);

    verify(emailVerificationService).issueCode(USER_ID);

    verifyNoInteractions(verificationMailService);
  }

  @Test
  @DisplayName("Redis処理がタイムアウトした場合はメールを送信せずNOT_SENTを返す")
  void returnsNotSentWhenRedisTimesOut() {

    SignupRequest request = createSignupRequest();

    mockSuccessfulSignup(request);

    when(emailVerificationService.issueCode(USER_ID))
        .thenThrow(new QueryTimeoutException("Redis command timed out."));

    SignupResponse response = authService.signup(request);

    assertSignupResponse(response, VerificationDeliveryStatus.NOT_SENT);

    verify(emailVerificationService).issueCode(USER_ID);

    verifyNoInteractions(verificationMailService);
  }

  @Test
  @DisplayName("認証コード発行時の内部エラーを正常レスポンスに変換しない")
  void propagatesUnexpectedCodeIssuanceFailure() {

    SignupRequest request = createSignupRequest();

    mockSuccessfulSignup(request);

    IllegalStateException failure = new IllegalStateException("Unexpected code issuance failure.");

    when(emailVerificationService.issueCode(USER_ID)).thenThrow(failure);

    assertThatThrownBy(() -> authService.signup(request)).isSameAs(failure);

    verifyNoInteractions(verificationMailService);
  }

  @Test
  @DisplayName("メール送信に失敗した場合はNOT_CONFIRMEDを返す")
  void returnsNotConfirmedWhenEmailDeliveryFails() {

    SignupRequest request = createSignupRequest();

    mockSuccessfulSignup(request);

    mockSuccessfulCodeIssuance();

    doThrow(new BusinessException(MailErrorCode.MAIL_SEND_FAILED))
        .when(verificationMailService)
        .sendVerificationCode(EMAIL, VERIFICATION_CODE);

    SignupResponse response = authService.signup(request);

    assertSignupResponse(response, VerificationDeliveryStatus.NOT_CONFIRMED);

    InOrder order =
        inOrder(signupTransactionService, emailVerificationService, verificationMailService);

    order.verify(signupTransactionService).signup(request);

    order.verify(emailVerificationService).issueCode(USER_ID);

    order.verify(verificationMailService).sendVerificationCode(EMAIL, VERIFICATION_CODE);

    order.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName("メール送信エラー以外のビジネス例外はそのまま送出する")
  void propagatesOtherBusinessException() {

    SignupRequest request = createSignupRequest();

    mockSuccessfulSignup(request);

    mockSuccessfulCodeIssuance();

    BusinessException failure = new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);

    doThrow(failure).when(verificationMailService).sendVerificationCode(EMAIL, VERIFICATION_CODE);

    assertThatThrownBy(() -> authService.signup(request)).isSameAs(failure);
  }

  @Test
  @DisplayName("メール送信時の内部エラーを正常レスポンスに変換しない")
  void propagatesUnexpectedEmailDeliveryFailure() {

    SignupRequest request = createSignupRequest();

    mockSuccessfulSignup(request);

    mockSuccessfulCodeIssuance();

    IllegalStateException failure = new IllegalStateException("Unexpected email delivery failure.");

    doThrow(failure).when(verificationMailService).sendVerificationCode(EMAIL, VERIFICATION_CODE);

    assertThatThrownBy(() -> authService.signup(request)).isSameAs(failure);
  }

  private SignupRequest createSignupRequest() {

    return new SignupRequest(EMAIL, RAW_PASSWORD, DISPLAY_NAME);
  }

  private SignupTransactionResult createTransactionResult() {

    return new SignupTransactionResult(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.PENDING);
  }

  private void mockSuccessfulSignup(SignupRequest request) {

    when(signupTransactionService.signup(request)).thenReturn(createTransactionResult());
  }

  private void mockSuccessfulCodeIssuance() {

    when(emailVerificationService.issueCode(USER_ID)).thenReturn(VERIFICATION_CODE);
  }

  private void assertSignupResponse(
      SignupResponse response, VerificationDeliveryStatus expectedDeliveryStatus) {

    assertThat(response.userId()).isEqualTo(USER_ID);

    assertThat(response.email()).isEqualTo(EMAIL);

    assertThat(response.displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(response.status()).isEqualTo(UserStatus.PENDING);

    assertThat(response.verificationDeliveryStatus()).isEqualTo(expectedDeliveryStatus);
  }
}
