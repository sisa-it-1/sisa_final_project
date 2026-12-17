package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.IssuedAccessToken;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseCookie;

@ExtendWith(MockitoExtension.class)
@DisplayName("ログインサービス単体テスト")
class LoginServiceTest {

  private static final Long USER_ID = 1L;

  private static final String EMAIL = "user@example.com";

  private static final String PASSWORD = "TestPassword123!";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String ACCESS_TOKEN_VALUE = "test-access-token";

  private static final String REFRESH_TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final Instant NOW = Instant.parse("2026-12-13T07:00:00Z");

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private static final LoginRequest REQUEST = new LoginRequest(EMAIL, PASSWORD);

  private static final LocalAuthenticationResult AUTHENTICATED_USER =
      new LocalAuthenticationResult(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

  private static final IssuedAccessToken ACCESS_TOKEN =
      new IssuedAccessToken(ACCESS_TOKEN_VALUE, NOW, NOW.plusSeconds(900));

  private static final IssuedRefreshToken REFRESH_TOKEN =
      new IssuedRefreshToken(REFRESH_TOKEN_VALUE, FAMILY_ID, NOW, NOW.plus(Duration.ofDays(7)));

  private static final ResponseCookie COOKIE =
      ResponseCookie.from("refresh_token", REFRESH_TOKEN_VALUE)
          .httpOnly(true)
          .secure(true)
          .sameSite("Lax")
          .path("/api/auth")
          .maxAge(Duration.ofDays(7))
          .build();

  @Mock private LocalAuthenticationService localAuthenticationService;

  @Mock private JwtTokenProvider jwtTokenProvider;

  @Mock private RefreshTokenService refreshTokenService;

  @Mock private RefreshTokenCookieFactory refreshTokenCookieFactory;

  private LoginService service;

  @BeforeEach
  void setUp() {

    service = createService(CLOCK);
  }

  @Test
  @DisplayName("認証成功時にAccess TokenとRefresh Tokenを発行する")
  void logsInSuccessfully() {

    mockSuccessfulAuthentication();

    mockSuccessfulTokenIssuance();

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    LoginResult result = service.login(REQUEST);

    LoginResponse response = result.response();

    assertThat(response.accessToken()).isEqualTo(ACCESS_TOKEN_VALUE);

    assertThat(response.tokenType()).isEqualTo("Bearer");

    assertThat(response.scope()).isEqualTo(AuthScope.ACCOUNT);

    assertThat(response.tenantId()).isNull();

    assertThat(response.expiresIn()).isEqualTo(900L);

    assertThat(response.user().userId()).isEqualTo(USER_ID);

    assertThat(response.user().email()).isEqualTo(EMAIL);

    assertThat(response.user().displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(response.user().status()).isEqualTo(UserStatus.ACTIVE);

    assertThat(result.refreshTokenCookie()).isSameAs(COOKIE);

    assertThat(result.toString())
        .isEqualTo("LoginResult[REDACTED]")
        .doesNotContain(PASSWORD, EMAIL, ACCESS_TOKEN_VALUE, REFRESH_TOKEN_VALUE);

    InOrder order =
        inOrder(
            localAuthenticationService,
            jwtTokenProvider,
            refreshTokenService,
            refreshTokenCookieFactory);

    order.verify(localAuthenticationService).authenticate(REQUEST);

    order.verify(refreshTokenService).issueRefreshToken(USER_ID);

    order
        .verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    order.verify(refreshTokenCookieFactory).create(REFRESH_TOKEN);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(
        localAuthenticationService,
        jwtTokenProvider,
        refreshTokenService,
        refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {"LOGIN_FAILED", "LOGIN_OPERATION_FAILED"})
  @DisplayName("Local認証失敗時はTokenを発行しない")
  void rejectsAuthenticationFailure(AuthErrorCode errorCode) {

    when(localAuthenticationService.authenticate(REQUEST))
        .thenThrow(new BusinessException(errorCode));

    assertLoginFailure(service, errorCode);

    verify(localAuthenticationService).authenticate(REQUEST);

    verifyNoInteractions(jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("認証トランザクションの内部障害時はTokenを発行しない")
  void handlesUnexpectedAuthenticationFailure() {

    when(localAuthenticationService.authenticate(REQUEST))
        .thenThrow(new IllegalStateException("Authentication error. " + EMAIL + " " + PASSWORD));

    assertLoginFailure(service, AuthErrorCode.LOGIN_OPERATION_FAILED);

    verifyNoInteractions(jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("Access Token発行失敗時はRefresh Familyを失効させる")
  void rejectsAccessTokenIssuanceFailure() {

    mockSuccessfulAuthentication();

    when(refreshTokenService.issueRefreshToken(USER_ID)).thenReturn(REFRESH_TOKEN);

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenThrow(new IllegalStateException("JWT issuance error. " + ACCESS_TOKEN_VALUE));

    assertLoginFailure(service, AuthErrorCode.LOGIN_OPERATION_FAILED);

    verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    InOrder compensationOrder = inOrder(refreshTokenService, jwtTokenProvider);

    compensationOrder.verify(refreshTokenService).issueRefreshToken(USER_ID);

    compensationOrder
        .verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    compensationOrder.verify(refreshTokenService).revokeRefreshToken(REFRESH_TOKEN_VALUE);

    verifyNoMoreInteractions(refreshTokenService, jwtTokenProvider);

    verifyNoInteractions(refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {"REFRESH_TOKEN_UNAVAILABLE", "REFRESH_TOKEN_OPERATION_FAILED"})
  @DisplayName("Refresh Token発行時の業務例外を維持する")
  void preservesRefreshTokenFailure(AuthErrorCode errorCode) {

    mockSuccessfulAuthentication();

    when(refreshTokenService.issueRefreshToken(USER_ID))
        .thenThrow(new BusinessException(errorCode));

    assertLoginFailure(service, errorCode);

    verify(refreshTokenService).issueRefreshToken(USER_ID);

    verifyNoMoreInteractions(refreshTokenService);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("Refresh Token発行時の予期しない例外を安全に処理する")
  void handlesUnexpectedRefreshTokenFailure() {

    mockSuccessfulAuthentication();

    when(refreshTokenService.issueRefreshToken(USER_ID))
        .thenThrow(new IllegalStateException("Refresh token error. " + REFRESH_TOKEN_VALUE));

    assertLoginFailure(service, AuthErrorCode.LOGIN_OPERATION_FAILED);

    verify(refreshTokenService).issueRefreshToken(USER_ID);

    verifyNoMoreInteractions(refreshTokenService);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Cookie生成失敗時は発行済みRefresh Tokenを失効させる")
  void revokesRefreshTokenWhenCookieCreationFails(boolean revoked) {

    mockSuccessfulAuthentication();

    mockSuccessfulTokenIssuance();

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN))
        .thenThrow(new IllegalStateException("Cookie creation error. " + REFRESH_TOKEN_VALUE));

    when(refreshTokenService.revokeRefreshToken(REFRESH_TOKEN_VALUE)).thenReturn(revoked);

    assertLoginFailure(service, AuthErrorCode.LOGIN_OPERATION_FAILED);

    InOrder order = inOrder(refreshTokenService, refreshTokenCookieFactory);

    order.verify(refreshTokenService).issueRefreshToken(USER_ID);

    order.verify(refreshTokenCookieFactory).create(REFRESH_TOKEN);

    order.verify(refreshTokenService).revokeRefreshToken(REFRESH_TOKEN_VALUE);

    order.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName("失効処理が失敗してもログイン成功として扱わない")
  void preservesLoginFailureWhenCleanupFails() {

    mockSuccessfulAuthentication();

    mockSuccessfulTokenIssuance();

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN))
        .thenThrow(new IllegalStateException("Cookie creation error."));

    when(refreshTokenService.revokeRefreshToken(REFRESH_TOKEN_VALUE))
        .thenThrow(new BusinessException(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE));

    assertLoginFailure(service, AuthErrorCode.LOGIN_OPERATION_FAILED);

    verify(refreshTokenService).revokeRefreshToken(REFRESH_TOKEN_VALUE);
  }

  @Test
  @DisplayName("Access Tokenの残存有効期間を返す")
  void returnsRemainingAccessTokenLifetime() {

    LoginService laterService = createService(Clock.fixed(NOW.plusMillis(1500), ZoneOffset.UTC));

    mockSuccessfulAuthentication();

    mockSuccessfulTokenIssuance();

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    LoginResult result = laterService.login(REQUEST);

    assertThat(result.response().expiresIn()).isEqualTo(898L);
  }

  @ParameterizedTest
  @ValueSource(longs = {899001L, 900000L, 901000L})
  @DisplayName("Access Tokenの残存期間が不足する場合はログインを拒否する")
  void rejectsInsufficientAccessTokenLifetime(long elapsedMillis) {

    LoginService laterService =
        createService(Clock.fixed(NOW.plusMillis(elapsedMillis), ZoneOffset.UTC));

    mockSuccessfulAuthentication();

    mockSuccessfulTokenIssuance();

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    when(refreshTokenService.revokeRefreshToken(REFRESH_TOKEN_VALUE)).thenReturn(true);

    assertLoginFailure(laterService, AuthErrorCode.LOGIN_OPERATION_FAILED);

    verify(refreshTokenService).revokeRefreshToken(REFRESH_TOKEN_VALUE);
  }

  private LoginService createService(Clock clock) {

    // 共通セッション発行コンポーネントの実装を使用し、
    // リファクタリング前のログイン契約を維持する。
    LoginSessionIssuer issuer =
        new LoginSessionIssuer(
            jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory, clock);

    return new LoginService(localAuthenticationService, issuer);
  }

  private void mockSuccessfulAuthentication() {

    when(localAuthenticationService.authenticate(REQUEST)).thenReturn(AUTHENTICATED_USER);
  }

  private void mockSuccessfulTokenIssuance() {

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenReturn(ACCESS_TOKEN);

    when(refreshTokenService.issueRefreshToken(USER_ID)).thenReturn(REFRESH_TOKEN);
  }

  private static void assertLoginFailure(
      LoginService loginService, AuthErrorCode expectedErrorCode) {

    assertThatThrownBy(() -> loginService.login(REQUEST))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

              assertThat(exception.getMessage())
                  .isEqualTo(expectedErrorCode.getMessage())
                  .doesNotContain(PASSWORD, EMAIL, ACCESS_TOKEN_VALUE, REFRESH_TOKEN_VALUE);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString())
                  .doesNotContain(PASSWORD, EMAIL, ACCESS_TOKEN_VALUE, REFRESH_TOKEN_VALUE);
            });
  }
}
