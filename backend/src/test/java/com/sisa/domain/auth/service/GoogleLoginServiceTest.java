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

import com.sisa.domain.auth.dto.request.GoogleLoginRequest;
import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.http.ResponseCookie;

@DisplayName("GoogleログインService単体テスト")
class GoogleLoginServiceTest {

  private static final String CREDENTIAL = "mock.google.id-token";

  private static final String CHALLENGE_ID = "A".repeat(43);

  private static final GoogleLoginRequest REQUEST = new GoogleLoginRequest(CREDENTIAL);

  private static final AuthenticatedUser AUTHENTICATED_USER =
      new AuthenticatedUser(100L, "google-user@gmail.com", "Googleユーザー", UserStatus.ACTIVE);

  private static final LoginUserResponse LOGIN_USER =
      new LoginUserResponse(
          AUTHENTICATED_USER.userId(),
          AUTHENTICATED_USER.email(),
          AUTHENTICATED_USER.displayName(),
          AUTHENTICATED_USER.status());

  private GoogleAuthenticationService googleAuthenticationService;

  private LoginSessionIssuer loginSessionIssuer;

  private GoogleLoginService service;

  @BeforeEach
  void setUp() {

    googleAuthenticationService = mock(GoogleAuthenticationService.class);

    loginSessionIssuer = mock(LoginSessionIssuer.class);

    service = new GoogleLoginService(googleAuthenticationService, loginSessionIssuer);
  }

  @Test
  @DisplayName("Google認証完了後に共通ログインセッションを発行する")
  void issuesSessionAfterAuthentication() {

    prepareAuthenticatedUser();

    LoginResult expected = createLoginResult();

    when(loginSessionIssuer.issue(LOGIN_USER)).thenReturn(expected);

    LoginResult result = service.login(REQUEST, CHALLENGE_ID);

    assertThat(result).isSameAs(expected);

    InOrder order = inOrder(googleAuthenticationService, loginSessionIssuer);

    order.verify(googleAuthenticationService).authenticate(CREDENTIAL, CHALLENGE_ID);

    order.verify(loginSessionIssuer).issue(LOGIN_USER);

    verifyNoMoreInteractions(googleAuthenticationService, loginSessionIssuer);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {
        "GOOGLE_AUTH_DISABLED",
        "GOOGLE_ID_TOKEN_INVALID",
        "GOOGLE_CHALLENGE_INVALID",
        "GOOGLE_LOGIN_FAILED",
        "GOOGLE_ACCOUNT_CONFLICT",
        "GOOGLE_AUTH_UNAVAILABLE",
        "GOOGLE_AUTH_OPERATION_FAILED"
      })
  @DisplayName("Google認証失敗時はログインセッションを発行しない")
  void rejectsAuthenticationFailure(AuthErrorCode errorCode) {

    BusinessException failure = new BusinessException(errorCode);

    when(googleAuthenticationService.authenticate(CREDENTIAL, CHALLENGE_ID)).thenThrow(failure);

    assertThatThrownBy(() -> service.login(REQUEST, CHALLENGE_ID)).isSameAs(failure);

    verify(googleAuthenticationService).authenticate(CREDENTIAL, CHALLENGE_ID);

    verifyNoInteractions(loginSessionIssuer);

    verifyNoMoreInteractions(googleAuthenticationService);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {"REFRESH_TOKEN_UNAVAILABLE", "REFRESH_TOKEN_OPERATION_FAILED"})
  @DisplayName("共通セッション発行の業務エラーを維持する")
  void preservesSessionIssuanceFailure(AuthErrorCode errorCode) {

    prepareAuthenticatedUser();

    BusinessException failure = new BusinessException(errorCode);

    when(loginSessionIssuer.issue(LOGIN_USER)).thenThrow(failure);

    assertThatThrownBy(() -> service.login(REQUEST, CHALLENGE_ID)).isSameAs(failure);

    verifyAuthenticationAndIssuance();
  }

  @Test
  @DisplayName("予期しないGoogle認証障害を内部エラーに変換する")
  void handlesUnexpectedAuthenticationFailure() {

    when(googleAuthenticationService.authenticate(CREDENTIAL, CHALLENGE_ID))
        .thenThrow(new IllegalStateException("Sensitive authentication detail."));

    assertOperationFailure();

    verify(googleAuthenticationService).authenticate(CREDENTIAL, CHALLENGE_ID);

    verifyNoInteractions(loginSessionIssuer);
  }

  @Test
  @DisplayName("予期しないセッション発行障害を内部エラーに変換する")
  void handlesUnexpectedSessionFailure() {

    prepareAuthenticatedUser();

    when(loginSessionIssuer.issue(LOGIN_USER))
        .thenThrow(new IllegalStateException("Sensitive session detail."));

    assertOperationFailure();

    verifyAuthenticationAndIssuance();
  }

  @Test
  @DisplayName("認証結果がnullの場合はセッションを発行しない")
  void rejectsNullAuthenticatedUser() {

    when(googleAuthenticationService.authenticate(CREDENTIAL, CHALLENGE_ID)).thenReturn(null);

    assertOperationFailure();

    verifyNoInteractions(loginSessionIssuer);
  }

  @Test
  @DisplayName("セッション発行結果がnullの場合は成功として扱わない")
  void rejectsNullLoginResult() {

    prepareAuthenticatedUser();

    when(loginSessionIssuer.issue(any(LoginUserResponse.class))).thenReturn(null);

    assertOperationFailure();

    verifyAuthenticationAndIssuance();
  }

  private void prepareAuthenticatedUser() {

    when(googleAuthenticationService.authenticate(CREDENTIAL, CHALLENGE_ID))
        .thenReturn(AUTHENTICATED_USER);
  }

  private void verifyAuthenticationAndIssuance() {

    InOrder order = inOrder(googleAuthenticationService, loginSessionIssuer);

    order.verify(googleAuthenticationService).authenticate(CREDENTIAL, CHALLENGE_ID);

    order.verify(loginSessionIssuer).issue(LOGIN_USER);

    verifyNoMoreInteractions(googleAuthenticationService, loginSessionIssuer);
  }

  private void assertOperationFailure() {

    assertThatThrownBy(() -> service.login(REQUEST, CHALLENGE_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode())
                  .isEqualTo(AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString())
                  .doesNotContain(
                      CREDENTIAL,
                      CHALLENGE_ID,
                      "Sensitive authentication detail.",
                      "Sensitive session detail.");
            });
  }

  private static LoginResult createLoginResult() {

    LoginResponse response =
        new LoginResponse("test-access-token", "Bearer", 899L, LOGIN_USER, TenantContext.account());

    ResponseCookie cookie =
        ResponseCookie.from("refresh_token", "test-refresh-token")
            .httpOnly(true)
            .secure(true)
            .sameSite("Lax")
            .path("/api/auth")
            .build();

    return new LoginResult(response, cookie);
  }
}
