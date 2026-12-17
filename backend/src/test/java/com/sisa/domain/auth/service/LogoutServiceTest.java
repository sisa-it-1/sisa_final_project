package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(MockitoExtension.class)
@DisplayName("ログアウトサービス単体テスト")
class LogoutServiceTest {

  private static final String COOKIE_NAME = "refresh_token";

  private static final String TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String OTHER_TOKEN_VALUE = "A".repeat(43);

  private static final String SENSITIVE_MESSAGE = "Sensitive token: " + TOKEN_VALUE;

  private static final ResponseCookie DELETION_COOKIE =
      ResponseCookie.from(COOKIE_NAME, "")
          .httpOnly(true)
          .secure(true)
          .sameSite("Lax")
          .path("/api/auth")
          .maxAge(Duration.ZERO)
          .build();

  @Spy
  private RefreshTokenCookieResolver refreshTokenCookieResolver = new RefreshTokenCookieResolver();

  @Mock private RefreshTokenService refreshTokenService;

  @Mock private RefreshTokenCookieFactory refreshTokenCookieFactory;

  private LogoutService service;

  @BeforeEach
  void setUp() {

    service =
        new LogoutService(
            refreshTokenCookieResolver, refreshTokenService, refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Family失効結果にかかわらず削除用Cookieを返す")
  void returnsDeletionCookieAfterRevocation(boolean revoked) {

    MockHttpServletRequest request = validRequest();

    when(refreshTokenService.revokeRefreshToken(TOKEN_VALUE)).thenReturn(revoked);

    when(refreshTokenCookieFactory.createDeletionCookie()).thenReturn(DELETION_COOKIE);

    ResponseCookie result = service.logout(request);

    assertDeletionCookie(result);

    InOrder order =
        inOrder(refreshTokenCookieResolver, refreshTokenService, refreshTokenCookieFactory);

    order.verify(refreshTokenCookieResolver).resolve(request);

    order.verify(refreshTokenService).revokeRefreshToken(TOKEN_VALUE);

    order.verify(refreshTokenCookieFactory).createDeletionCookie();

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(
        refreshTokenCookieResolver, refreshTokenService, refreshTokenCookieFactory);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidCookieRequests")
  @DisplayName("Cookieの欠落・不正形式・重複時はFamily失効を行わない")
  void skipsRevocationForInvalidCookie(String scenario, MockHttpServletRequest request) {

    when(refreshTokenCookieFactory.createDeletionCookie()).thenReturn(DELETION_COOKIE);

    ResponseCookie result = service.logout(request);

    assertDeletionCookie(result);

    InOrder order = inOrder(refreshTokenCookieResolver, refreshTokenCookieFactory);

    order.verify(refreshTokenCookieResolver).resolve(request);

    order.verify(refreshTokenCookieFactory).createDeletionCookie();

    order.verifyNoMoreInteractions();

    verifyNoInteractions(refreshTokenService);

    verifyNoMoreInteractions(refreshTokenCookieResolver, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("同じCookieで繰り返しログアウトしても正常終了する")
  void allowsRepeatedLogout() {

    MockHttpServletRequest request = validRequest();

    when(refreshTokenService.revokeRefreshToken(TOKEN_VALUE)).thenReturn(true, false);

    when(refreshTokenCookieFactory.createDeletionCookie()).thenReturn(DELETION_COOKIE);

    assertDeletionCookie(service.logout(request));

    assertDeletionCookie(service.logout(request));

    verify(refreshTokenCookieResolver, times(2)).resolve(request);

    verify(refreshTokenService, times(2)).revokeRefreshToken(TOKEN_VALUE);

    verify(refreshTokenCookieFactory, times(2)).createDeletionCookie();

    verifyNoMoreInteractions(
        refreshTokenCookieResolver, refreshTokenService, refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {"REFRESH_TOKEN_UNAVAILABLE", "REFRESH_TOKEN_OPERATION_FAILED"})
  @DisplayName("Family失効処理の既存エラーを維持しCookieを削除しない")
  void preservesRevocationFailure(AuthErrorCode errorCode) {

    MockHttpServletRequest request = validRequest();

    BusinessException failure = new BusinessException(errorCode);

    when(refreshTokenService.revokeRefreshToken(TOKEN_VALUE)).thenThrow(failure);

    assertThatThrownBy(() -> service.logout(request)).isSameAs(failure);

    verifyFailedRevocation(request);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {"REFRESH_TOKEN_INVALID", "LOGIN_FAILED"})
  @DisplayName("Family失効処理の予期しない業務例外を正常終了として扱わない")
  void rejectsUnexpectedRevocationBusinessFailure(AuthErrorCode errorCode) {

    MockHttpServletRequest request = validRequest();

    when(refreshTokenService.revokeRefreshToken(TOKEN_VALUE))
        .thenThrow(new BusinessException(errorCode));

    assertLogoutFailure(request);

    verifyFailedRevocation(request);
  }

  @Test
  @DisplayName("Family失効結果が不明な場合は再試行せず内部エラーを返す")
  void rejectsUnexpectedRevocationFailureWithoutRetry() {

    MockHttpServletRequest request = validRequest();

    when(refreshTokenService.revokeRefreshToken(TOKEN_VALUE))
        .thenThrow(new IllegalStateException(SENSITIVE_MESSAGE));

    assertLogoutFailure(request);

    verifyFailedRevocation(request);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {"REFRESH_TOKEN_UNAVAILABLE", "LOGIN_FAILED"})
  @DisplayName("Cookie取得時の不正Token以外の業務例外を握りつぶさない")
  void rejectsUnexpectedResolverBusinessFailure(AuthErrorCode errorCode) {

    MockHttpServletRequest request = validRequest();

    doThrow(new BusinessException(errorCode)).when(refreshTokenCookieResolver).resolve(request);

    assertLogoutFailure(request);

    verifyFailedResolution(request);
  }

  @Test
  @DisplayName("Cookie取得時の予期しない例外を正常終了として扱わない")
  void rejectsUnexpectedResolverFailure() {

    MockHttpServletRequest request = validRequest();

    doThrow(new IllegalStateException(SENSITIVE_MESSAGE))
        .when(refreshTokenCookieResolver)
        .resolve(request);

    assertLogoutFailure(request);

    verifyFailedResolution(request);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("削除用Cookie生成失敗時は内部エラーを返し再試行しない")
  void rejectsDeletionCookieCreationFailure(boolean validCookie) {

    MockHttpServletRequest request;

    if (validCookie) {

      request = validRequest();

      when(refreshTokenService.revokeRefreshToken(TOKEN_VALUE)).thenReturn(true);

      when(refreshTokenCookieFactory.createDeletionCookie())
          .thenThrow(new IllegalStateException(SENSITIVE_MESSAGE));

    } else {

      request = request();

      when(refreshTokenCookieFactory.createDeletionCookie())
          .thenThrow(new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID));
    }

    assertLogoutFailure(request);

    InOrder order =
        inOrder(refreshTokenCookieResolver, refreshTokenService, refreshTokenCookieFactory);

    order.verify(refreshTokenCookieResolver).resolve(request);

    if (validCookie) {

      order.verify(refreshTokenService).revokeRefreshToken(TOKEN_VALUE);

    } else {

      verifyNoInteractions(refreshTokenService);
    }

    order.verify(refreshTokenCookieFactory).createDeletionCookie();

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(
        refreshTokenCookieResolver, refreshTokenService, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("ログアウト内部エラーコードの仕様を確認する")
  void verifiesLogoutOperationErrorCode() {

    AuthErrorCode errorCode = AuthErrorCode.LOGOUT_OPERATION_FAILED;

    assertThat(errorCode.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);

    assertThat(errorCode.getCode()).isEqualTo("AUTH_LOGOUT_OPERATION_FAILED");

    assertThat(errorCode.getMessage()).isEqualTo("Logout operation failed.");
  }

  private static MockHttpServletRequest validRequest() {

    return request(new Cookie(COOKIE_NAME, TOKEN_VALUE));
  }

  private static MockHttpServletRequest request(Cookie... cookies) {

    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/logout");

    if (cookies.length > 0) {

      request.setCookies(cookies);
    }

    return request;
  }

  private static Stream<Arguments> invalidCookieRequests() {

    return Stream.of(
        Arguments.of("Cookie未存在", request()),
        Arguments.of("Refresh Token Cookie未存在", request(new Cookie("other_cookie", "value"))),
        Arguments.of("空のToken", request(new Cookie(COOKIE_NAME, ""))),
        Arguments.of("不正形式のToken", request(new Cookie(COOKIE_NAME, "invalid-token"))),
        Arguments.of(
            "同じTokenを持つCookieの重複",
            request(new Cookie(COOKIE_NAME, TOKEN_VALUE), new Cookie(COOKIE_NAME, TOKEN_VALUE))),
        Arguments.of(
            "異なるTokenを持つCookieの重複",
            request(
                new Cookie(COOKIE_NAME, TOKEN_VALUE), new Cookie(COOKIE_NAME, OTHER_TOKEN_VALUE))));
  }

  private static void assertDeletionCookie(ResponseCookie cookie) {

    assertThat(cookie).isSameAs(DELETION_COOKIE);

    assertThat(cookie.getName()).isEqualTo(COOKIE_NAME);

    assertThat(cookie.getValue()).isEmpty();

    assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);

    assertThat(cookie.isHttpOnly()).isTrue();

    assertThat(cookie.isSecure()).isTrue();

    assertThat(cookie.getSameSite()).isEqualTo("Lax");

    assertThat(cookie.getPath()).isEqualTo("/api/auth");

    assertThat(cookie.getDomain()).isNullOrEmpty();
  }

  private void assertLogoutFailure(MockHttpServletRequest request) {

    assertThatThrownBy(() -> service.logout(request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.LOGOUT_OPERATION_FAILED);

              assertThat(exception.getMessage()).isEqualTo("Logout operation failed.");

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString()).doesNotContain(TOKEN_VALUE, SENSITIVE_MESSAGE);
            });
  }

  private void verifyFailedResolution(MockHttpServletRequest request) {

    verify(refreshTokenCookieResolver).resolve(request);

    verifyNoMoreInteractions(refreshTokenCookieResolver);

    verifyNoInteractions(refreshTokenService, refreshTokenCookieFactory);
  }

  private void verifyFailedRevocation(MockHttpServletRequest request) {

    InOrder order = inOrder(refreshTokenCookieResolver, refreshTokenService);

    order.verify(refreshTokenCookieResolver).resolve(request);

    order.verify(refreshTokenService).revokeRefreshToken(TOKEN_VALUE);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(refreshTokenCookieResolver, refreshTokenService);

    verifyNoInteractions(refreshTokenCookieFactory);
  }
}
