package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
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
@DisplayName("共通ログインセッション発行単体テスト")
class LoginSessionIssuerTest {

  private static final Long USER_ID = 100L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String ACCESS_TOKEN_VALUE = "test-access-token";

  private static final String REFRESH_TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final Instant NOW = Instant.parse("2026-12-16T00:00:00Z");

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private static final LoginUserResponse USER =
      new LoginUserResponse(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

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

  @Mock private JwtTokenProvider jwtTokenProvider;

  @Mock private RefreshTokenService refreshTokenService;

  @Mock private RefreshTokenCookieFactory refreshTokenCookieFactory;

  private LoginSessionIssuer issuer;

  @BeforeEach
  void setUp() {

    issuer = createIssuer(CLOCK);
  }

  @Test
  @DisplayName("認証済み会員にAccess TokenとRefresh Tokenを発行する")
  void issuesLoginSession() {

    mockSuccessfulTokenIssuance();

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    LoginResult result = issuer.issue(USER);

    LoginResponse response = result.response();

    assertThat(response.accessToken()).isEqualTo(ACCESS_TOKEN_VALUE);

    assertThat(response.tokenType()).isEqualTo("Bearer");

    assertThat(response.scope()).isEqualTo(AuthScope.ACCOUNT);

    assertThat(response.tenantId()).isNull();

    assertThat(response.expiresIn()).isEqualTo(900L);

    assertThat(response.user()).isEqualTo(USER);

    assertThat(result.refreshTokenCookie()).isSameAs(COOKIE);

    assertThat(result.toString())
        .isEqualTo("LoginResult[REDACTED]")
        .doesNotContain(EMAIL, ACCESS_TOKEN_VALUE, REFRESH_TOKEN_VALUE);

    InOrder order = inOrder(jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory);

    order.verify(refreshTokenService).issueRefreshToken(USER_ID);

    order
        .verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    order.verify(refreshTokenCookieFactory).create(REFRESH_TOKEN);

    verifyNoMoreInteractions(jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("Access Token発行失敗時はRefresh Familyを失効させる")
  void stopsWhenAccessTokenIssuanceFails() {

    IllegalStateException failure =
        new IllegalStateException("Simulated access token issuance failure.");

    when(refreshTokenService.issueRefreshToken(USER_ID)).thenReturn(REFRESH_TOKEN);

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenThrow(failure);

    assertThatThrownBy(() -> issuer.issue(USER)).isSameAs(failure);

    verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    verifyNoMoreInteractions(jwtTokenProvider);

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
  @DisplayName("Refresh Token発行時の業務例外を変更しない")
  void preservesRefreshTokenBusinessFailure(AuthErrorCode errorCode) {

    BusinessException failure = new BusinessException(errorCode);

    when(refreshTokenService.issueRefreshToken(USER_ID)).thenThrow(failure);

    assertThatThrownBy(() -> issuer.issue(USER)).isSameAs(failure);

    verify(refreshTokenService).issueRefreshToken(USER_ID);

    verifyNoMoreInteractions(jwtTokenProvider, refreshTokenService);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("予期しないRefresh Token発行障害を呼び出し元へ伝播する")
  void propagatesUnexpectedRefreshTokenFailure() {

    IllegalStateException failure =
        new IllegalStateException("Simulated refresh token issuance failure.");

    when(refreshTokenService.issueRefreshToken(USER_ID)).thenThrow(failure);

    assertThatThrownBy(() -> issuer.issue(USER)).isSameAs(failure);

    verify(refreshTokenService).issueRefreshToken(USER_ID);

    verifyNoMoreInteractions(jwtTokenProvider, refreshTokenService);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Cookie生成失敗時はRefresh Tokenの失効を試みる")
  void revokesRefreshTokenWhenCookieCreationFails(boolean revoked) {

    mockSuccessfulTokenIssuance();

    IllegalStateException failure = new IllegalStateException("Simulated cookie creation failure.");

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenThrow(failure);

    when(refreshTokenService.revokeRefreshToken(REFRESH_TOKEN_VALUE)).thenReturn(revoked);

    assertThatThrownBy(() -> issuer.issue(USER)).isSameAs(failure);

    verifyCompensationOrder();
  }

  @Test
  @DisplayName("Cookie生成時の業務例外を維持しRefresh Tokenを失効させる")
  void preservesBusinessFailureAfterTokenIssuance() {

    mockSuccessfulTokenIssuance();

    BusinessException failure = new BusinessException(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenThrow(failure);

    when(refreshTokenService.revokeRefreshToken(REFRESH_TOKEN_VALUE)).thenReturn(true);

    assertThatThrownBy(() -> issuer.issue(USER)).isSameAs(failure);

    verifyCompensationOrder();
  }

  @Test
  @DisplayName("失効処理が失敗しても元のセッション発行例外を維持する")
  void preservesOriginalFailureWhenCompensationFails() {

    mockSuccessfulTokenIssuance();

    IllegalStateException originalFailure =
        new IllegalStateException("Simulated cookie creation failure.");

    BusinessException compensationFailure =
        new BusinessException(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenThrow(originalFailure);

    when(refreshTokenService.revokeRefreshToken(REFRESH_TOKEN_VALUE))
        .thenThrow(compensationFailure);

    assertThatThrownBy(() -> issuer.issue(USER)).isSameAs(originalFailure);

    verifyCompensationOrder();
  }

  @Test
  @DisplayName("Access Tokenの発行時刻ではなく残存有効期間を返す")
  void returnsRemainingAccessTokenLifetime() {

    LoginSessionIssuer laterIssuer =
        createIssuer(Clock.fixed(NOW.plusMillis(1500), ZoneOffset.UTC));

    mockSuccessfulTokenIssuance();

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    LoginResult result = laterIssuer.issue(USER);

    assertThat(result.response().expiresIn()).isEqualTo(898L);

    assertThat(result.refreshTokenCookie()).isSameAs(COOKIE);

    verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    verify(refreshTokenService).issueRefreshToken(USER_ID);

    verify(refreshTokenCookieFactory).create(REFRESH_TOKEN);

    verifyNoMoreInteractions(jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @ValueSource(longs = {899001L, 900000L, 901000L})
  @DisplayName("Access Tokenの残存期間が不足する場合はRefresh Tokenを失効させる")
  void rejectsInsufficientAccessTokenLifetime(long elapsedMillis) {

    LoginSessionIssuer laterIssuer =
        createIssuer(Clock.fixed(NOW.plusMillis(elapsedMillis), ZoneOffset.UTC));

    mockSuccessfulTokenIssuance();

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    when(refreshTokenService.revokeRefreshToken(REFRESH_TOKEN_VALUE)).thenReturn(true);

    assertThatThrownBy(() -> laterIssuer.issue(USER))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Access token has insufficient remaining lifetime.");

    verifyCompensationOrder();
  }

  private LoginSessionIssuer createIssuer(Clock clock) {

    return new LoginSessionIssuer(
        jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory, clock);
  }

  private void mockSuccessfulTokenIssuance() {

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenReturn(ACCESS_TOKEN);

    when(refreshTokenService.issueRefreshToken(USER_ID)).thenReturn(REFRESH_TOKEN);
  }

  private void verifyCompensationOrder() {

    InOrder order = inOrder(jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory);

    order.verify(refreshTokenService).issueRefreshToken(USER_ID);

    order
        .verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    order.verify(refreshTokenCookieFactory).create(REFRESH_TOKEN);

    order.verify(refreshTokenService).revokeRefreshToken(REFRESH_TOKEN_VALUE);

    verifyNoMoreInteractions(jwtTokenProvider, refreshTokenService, refreshTokenCookieFactory);
  }
}
