package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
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

  @Mock private SignupTransactionService signupTransactionService;

  @InjectMocks private AuthService authService;

  @Test
  @DisplayName("会員登録結果からメール送信状態を含むレスポンスを生成する")
  void createsSignupResponseFromTransactionResult() {
    SignupRequest request = createSignupRequest();

    SignupTransactionResult transactionResult =
        new SignupTransactionResult(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.PENDING);

    when(signupTransactionService.signup(request)).thenReturn(transactionResult);

    SignupResponse response = authService.signup(request);

    assertThat(response.userId()).isEqualTo(USER_ID);

    assertThat(response.email()).isEqualTo(EMAIL);

    assertThat(response.displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(response.status()).isEqualTo(UserStatus.PENDING);

    assertThat(response.verificationDeliveryStatus())
        .isEqualTo(VerificationDeliveryStatus.NOT_SENT);

    verify(signupTransactionService).signup(request);
  }

  @Test
  @DisplayName("会員登録処理に失敗した場合は元の例外を送出する")
  void propagatesTransactionServiceFailure() {
    SignupRequest request = createSignupRequest();

    BusinessException failure = new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS);

    when(signupTransactionService.signup(request)).thenThrow(failure);

    assertThatThrownBy(() -> authService.signup(request)).isSameAs(failure);

    verify(signupTransactionService).signup(request);
  }

  private SignupRequest createSignupRequest() {
    return new SignupRequest(EMAIL, RAW_PASSWORD, DISPLAY_NAME);
  }
}
