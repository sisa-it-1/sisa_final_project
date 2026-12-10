package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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

  @InjectMocks private AuthService authService;

  @Test
  @DisplayName("会員登録後に認証コードを発行してメールを送信する")
  void signsUpAndSendsVerificationEmail() {

    SignupRequest request = new SignupRequest("  USER@EXAMPLE.COM  ", RAW_PASSWORD, "  テストユーザー  ");

    SignupTransactionResult transactionResult = createTransactionResult();

    when(signupTransactionService.signup(request)).thenReturn(transactionResult);

    when(emailVerificationService.issueCode(USER_ID)).thenReturn(VERIFICATION_CODE);

    SignupResponse response = authService.signup(request);

    assertThat(response.userId()).isEqualTo(USER_ID);

    assertThat(response.email()).isEqualTo(EMAIL);

    assertThat(response.displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(response.status()).isEqualTo(UserStatus.PENDING);

    assertThat(response.verificationDeliveryStatus()).isEqualTo(VerificationDeliveryStatus.SENT);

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

  private SignupRequest createSignupRequest() {

    return new SignupRequest(EMAIL, RAW_PASSWORD, DISPLAY_NAME);
  }

  private SignupTransactionResult createTransactionResult() {

    return new SignupTransactionResult(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.PENDING);
  }
}
