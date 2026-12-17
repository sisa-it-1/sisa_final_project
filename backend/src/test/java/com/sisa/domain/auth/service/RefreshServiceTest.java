package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.response.RefreshResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.IssuedAccessToken;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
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
@DisplayName("Refreshサービス単体テスト")
class RefreshServiceTest {

  private static final Long USER_ID = 42L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "更新後のユーザー";

  private static final String OLD_REFRESH_TOKEN = "A".repeat(43);

  private static final String NEW_REFRESH_TOKEN = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String ACCESS_TOKEN_VALUE = "new-test-access-token";

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final Instant NOW = Instant.parse("2026-12-14T03:00:00Z");

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private static final AuthenticatedUser AUTHENTICATED_USER =
      new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

  private static final IssuedAccessToken ACCESS_TOKEN =
      new IssuedAccessToken(ACCESS_TOKEN_VALUE, NOW, NOW.plusSeconds(900));

  private static final IssuedRefreshToken REFRESH_TOKEN =
      new IssuedRefreshToken(NEW_REFRESH_TOKEN, FAMILY_ID, NOW, NOW.plusSeconds(480));

  private static final RotatedRefreshToken ROTATED_TOKEN =
      new RotatedRefreshToken(USER_ID, REFRESH_TOKEN, TenantContext.account());

  private static final ResponseCookie COOKIE =
      ResponseCookie.from("refresh_token", NEW_REFRESH_TOKEN)
          .httpOnly(true)
          .secure(true)
          .sameSite("Lax")
          .path("/api/auth")
          .maxAge(Duration.ofSeconds(480))
          .build();

  @Mock private RefreshTokenService refreshTokenService;

  @Mock private AuthenticatedUserService authenticatedUserService;

  @Mock private MembershipAccess membershipAccess;

  @Mock private JwtTokenProvider jwtTokenProvider;

  @Mock private RefreshTokenCookieFactory refreshTokenCookieFactory;

  private RefreshService service;

  @AfterEach
  void verifiesMembershipInteractions() {

    verifyNoMoreInteractions(membershipAccess);
  }

  @BeforeEach
  void setUp() {

    service = createService(CLOCK);
  }

  @Test
  @DisplayName("Rotation結果の会員IDを利用して新しいTokenを発行する")
  void refreshesSuccessfully() {

    mockSuccessfulRotationAndAuthentication();

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenReturn(ACCESS_TOKEN);

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    RefreshResult result = service.refresh(OLD_REFRESH_TOKEN);

    RefreshResponse response = result.response();

    assertThat(response.accessToken()).isEqualTo(ACCESS_TOKEN_VALUE);

    assertThat(response.tokenType()).isEqualTo("Bearer");

    assertThat(response.scope()).isEqualTo(AuthScope.ACCOUNT);

    assertThat(response.tenantId()).isNull();

    verifyNoInteractions(membershipAccess);

    assertThat(response.expiresIn()).isEqualTo(900L);

    assertThat(response.user().userId()).isEqualTo(USER_ID);

    assertThat(response.user().email()).isEqualTo(EMAIL);

    assertThat(response.user().displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(response.user().status()).isEqualTo(UserStatus.ACTIVE);

    assertThat(result.refreshTokenCookie()).isSameAs(COOKIE);

    assertThat(result.refreshTokenCookie().getValue()).isEqualTo(NEW_REFRESH_TOKEN);

    assertThat(result.refreshTokenCookie().getMaxAge()).isEqualTo(Duration.ofSeconds(480));

    assertThat(result.toString())
        .isEqualTo("RefreshResult[REDACTED]")
        .doesNotContain(
            OLD_REFRESH_TOKEN,
            NEW_REFRESH_TOKEN,
            ACCESS_TOKEN_VALUE,
            EMAIL,
            DISPLAY_NAME,
            FAMILY_ID.toString());

    InOrder order =
        inOrder(
            refreshTokenService,
            authenticatedUserService,
            jwtTokenProvider,
            refreshTokenCookieFactory);

    order.verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    order.verify(authenticatedUserService).load(USER_ID);

    order
        .verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    order.verify(refreshTokenCookieFactory).create(REFRESH_TOKEN);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(
        refreshTokenService, authenticatedUserService, jwtTokenProvider, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("Access Tokenの残存有効期間を秒単位で返す")
  void returnsRemainingAccessTokenLifetime() {

    RefreshService laterService = createService(Clock.fixed(NOW.plusMillis(1500), ZoneOffset.UTC));

    mockSuccessfulRotationAndAuthentication();

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenReturn(ACCESS_TOKEN);

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    RefreshResult result = laterService.refresh(OLD_REFRESH_TOKEN);

    assertThat(result.response().expiresIn()).isEqualTo(898L);

    verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    verifyNoMoreInteractions(refreshTokenService);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {
        "REFRESH_TOKEN_INVALID",
        "REFRESH_TOKEN_UNAVAILABLE",
        "REFRESH_TOKEN_OPERATION_FAILED"
      })
  @DisplayName("Rotation失敗時は既存のエラーを維持し後続処理を行わない")
  void preservesRotationFailure(AuthErrorCode errorCode) {

    when(refreshTokenService.rotateRefreshToken(OLD_REFRESH_TOKEN))
        .thenThrow(new BusinessException(errorCode));

    assertRefreshFailure(service, errorCode);

    verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    verifyNoMoreInteractions(refreshTokenService);

    verifyNoInteractions(authenticatedUserService, jwtTokenProvider, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("Rotation結果が不明な場合は再試行や追加のToken操作を行わない")
  void rejectsUnexpectedRotationFailure() {

    when(refreshTokenService.rotateRefreshToken(OLD_REFRESH_TOKEN))
        .thenThrow(new IllegalStateException("Rotation error. " + OLD_REFRESH_TOKEN));

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    verifyNoMoreInteractions(refreshTokenService);

    verifyNoInteractions(authenticatedUserService, jwtTokenProvider, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("認証不可能な会員を401として扱いFamilyを失効させる")
  void rejectsUnauthenticatableUser() {

    mockSuccessfulRotation();

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(true);

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_INVALID);

    InOrder order = inOrder(refreshTokenService, authenticatedUserService);

    order.verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    order.verify(authenticatedUserService).load(USER_ID);

    order.verify(refreshTokenService).revokeRefreshToken(NEW_REFRESH_TOKEN);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(refreshTokenService, authenticatedUserService);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("会員情報取得時の内部エラーを401ではなく500として扱う")
  void rejectsDatabaseBusinessFailure() {

    mockSuccessfulRotation();

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new BusinessException(CommonErrorCode.INTERNAL_SERVER_ERROR));

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(true);

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    verify(refreshTokenService).revokeRefreshToken(NEW_REFRESH_TOKEN);

    verifyNoMoreInteractions(refreshTokenService);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("会員情報取得時の予期しない例外でもFamilyを失効させる")
  void rejectsUnexpectedDatabaseFailure() {

    mockSuccessfulRotation();

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new IllegalStateException("Database error. " + EMAIL));

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(true);

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    verify(refreshTokenService).revokeRefreshToken(NEW_REFRESH_TOKEN);

    verifyNoMoreInteractions(refreshTokenService);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }

  @Test
  @DisplayName("Access Token発行失敗時はFamilyを失効させCookieを生成しない")
  void revokesFamilyWhenAccessTokenIssuanceFails() {

    mockSuccessfulRotationAndAuthentication();

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenThrow(new IllegalStateException("JWT issuance error. " + ACCESS_TOKEN_VALUE));

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(true);

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    InOrder order = inOrder(refreshTokenService, authenticatedUserService, jwtTokenProvider);

    order.verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    order.verify(authenticatedUserService).load(USER_ID);

    order
        .verify(jwtTokenProvider)
        .issueAccessToken(USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID));

    order.verify(refreshTokenService).revokeRefreshToken(NEW_REFRESH_TOKEN);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(refreshTokenService, authenticatedUserService, jwtTokenProvider);

    verifyNoInteractions(refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Cookie生成失敗時はFamily失効を試行し認証成功を返さない")
  void revokesFamilyWhenCookieCreationFails(boolean revoked) {

    mockSuccessfulRotationAndAuthentication();

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenReturn(ACCESS_TOKEN);

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN))
        .thenThrow(new IllegalStateException("Cookie creation error. " + NEW_REFRESH_TOKEN));

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(revoked);

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    InOrder order = inOrder(refreshTokenService, refreshTokenCookieFactory);

    order.verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    order.verify(refreshTokenCookieFactory).create(REFRESH_TOKEN);

    order.verify(refreshTokenService).revokeRefreshToken(NEW_REFRESH_TOKEN);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(refreshTokenService, refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Family失効処理が失敗しても元の401または500エラーを維持する")
  void preservesOriginalFailureWhenCleanupFails(boolean invalidUser) {

    mockSuccessfulRotation();

    if (invalidUser) {

      when(authenticatedUserService.load(USER_ID))
          .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));

    } else {

      when(authenticatedUserService.load(USER_ID))
          .thenThrow(new BusinessException(CommonErrorCode.INTERNAL_SERVER_ERROR));
    }

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN))
        .thenThrow(new BusinessException(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE));

    AuthErrorCode expected =
        invalidUser
            ? AuthErrorCode.REFRESH_TOKEN_INVALID
            : AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED;

    assertRefreshFailure(service, expected);

    verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    verify(refreshTokenService).revokeRefreshToken(NEW_REFRESH_TOKEN);

    verifyNoMoreInteractions(refreshTokenService);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @ValueSource(longs = {899001L, 900000L, 901000L})
  @DisplayName("Access Tokenの残存期間が不足する場合はFamilyを失効させる")
  void rejectsInsufficientAccessTokenLifetime(long elapsedMillis) {

    RefreshService laterService =
        createService(Clock.fixed(NOW.plusMillis(elapsedMillis), ZoneOffset.UTC));

    mockSuccessfulRotationAndAuthentication();

    when(jwtTokenProvider.issueAccessToken(
            USER_ID, new AccessTokenContext(TenantContext.account(), FAMILY_ID)))
        .thenReturn(ACCESS_TOKEN);

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(true);

    assertRefreshFailure(laterService, AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    verify(refreshTokenService).revokeRefreshToken(NEW_REFRESH_TOKEN);

    verifyNoMoreInteractions(refreshTokenService);
  }

  private RefreshService createService(Clock clock) {

    return new RefreshService(
        refreshTokenService,
        authenticatedUserService,
        membershipAccess,
        jwtTokenProvider,
        refreshTokenCookieFactory,
        clock);
  }

  private void mockSuccessfulRotation() {

    when(refreshTokenService.rotateRefreshToken(OLD_REFRESH_TOKEN)).thenReturn(ROTATED_TOKEN);
  }

  private void mockSuccessfulRotationAndAuthentication() {

    mockSuccessfulRotation();

    when(authenticatedUserService.load(USER_ID)).thenReturn(AUTHENTICATED_USER);
  }

  private static void assertRefreshFailure(
      RefreshService refreshService, AuthErrorCode expectedErrorCode) {

    assertThatThrownBy(() -> refreshService.refresh(OLD_REFRESH_TOKEN))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

              assertThat(exception.getMessage()).isEqualTo(expectedErrorCode.getMessage());

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString())
                  .doesNotContain(
                      OLD_REFRESH_TOKEN,
                      NEW_REFRESH_TOKEN,
                      ACCESS_TOKEN_VALUE,
                      EMAIL,
                      DISPLAY_NAME,
                      FAMILY_ID.toString());
            });
  }

  @Test
  @DisplayName("Refresh時にRedisのTENANT認証コンテキストを維持する")
  void preservesTenantContextInRefreshResponse() {

    TenantContext tenantContext = TenantContext.tenant(Long.MAX_VALUE);

    RotatedRefreshToken rotated = new RotatedRefreshToken(USER_ID, REFRESH_TOKEN, tenantContext);

    when(refreshTokenService.rotateRefreshToken(OLD_REFRESH_TOKEN)).thenReturn(rotated);

    when(authenticatedUserService.load(USER_ID)).thenReturn(AUTHENTICATED_USER);

    AccessTokenContext expectedContext = new AccessTokenContext(tenantContext, FAMILY_ID);

    when(jwtTokenProvider.issueAccessToken(USER_ID, expectedContext)).thenReturn(ACCESS_TOKEN);

    when(refreshTokenCookieFactory.create(REFRESH_TOKEN)).thenReturn(COOKIE);

    RefreshResult result = service.refresh(OLD_REFRESH_TOKEN);

    assertThat(result.response().scope()).isEqualTo(AuthScope.TENANT);

    assertThat(result.response().tenantId()).isEqualTo(Long.toString(Long.MAX_VALUE));

    assertThat(result.response().accessToken()).isEqualTo(ACCESS_TOKEN_VALUE);

    assertThat(result.refreshTokenCookie()).isSameAs(COOKIE);

    InOrder order =
        inOrder(
            refreshTokenService,
            authenticatedUserService,
            membershipAccess,
            jwtTokenProvider,
            refreshTokenCookieFactory);

    order.verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    order.verify(authenticatedUserService).load(USER_ID);

    order.verify(membershipAccess).requireTenant(USER_ID, Long.MAX_VALUE);

    order.verify(jwtTokenProvider).issueAccessToken(USER_ID, expectedContext);

    order.verify(refreshTokenCookieFactory).create(REFRESH_TOKEN);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(
        refreshTokenService,
        authenticatedUserService,
        membershipAccess,
        jwtTokenProvider,
        refreshTokenCookieFactory);
  }

  @ParameterizedTest
  @EnumSource(
      value = OrganizationErrorCode.class,
      names = {"MEMBERSHIP_REQUIRED", "NOT_FOUND"})
  @DisplayName("無効な会社所属では401を返しFamilyを失効させる")
  void rejectsInvalidTenantMembership(OrganizationErrorCode errorCode) {

    mockTenantRotationAndAuthentication();

    doThrow(new BusinessException(errorCode)).when(membershipAccess).requireTenant(USER_ID, 101L);

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(true);

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_INVALID);

    verifyTenantRejection();
  }

  @Test
  @DisplayName("会社所属確認時のDB障害は500として扱う")
  void rejectsMembershipDatabaseFailure() {

    mockTenantRotationAndAuthentication();

    doThrow(new IllegalStateException("Membership database failure. " + EMAIL))
        .when(membershipAccess)
        .requireTenant(USER_ID, 101L);

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(true);

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verifyTenantRejection();
  }

  @Test
  @DisplayName("想定外の組織エラーを所属不正と混同しない")
  void rejectsUnexpectedOrganizationError() {

    mockTenantRotationAndAuthentication();

    doThrow(new BusinessException(OrganizationErrorCode.FORBIDDEN))
        .when(membershipAccess)
        .requireTenant(USER_ID, 101L);

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN)).thenReturn(true);

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verifyTenantRejection();
  }

  @Test
  @DisplayName("所属不正時のFamily失効障害でもTokenを発行しない")
  void rejectsInvalidMembershipWhenCleanupFails() {

    mockTenantRotationAndAuthentication();

    doThrow(new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED))
        .when(membershipAccess)
        .requireTenant(USER_ID, 101L);

    when(refreshTokenService.revokeRefreshToken(NEW_REFRESH_TOKEN))
        .thenThrow(new BusinessException(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE));

    assertRefreshFailure(service, AuthErrorCode.REFRESH_TOKEN_INVALID);

    verifyTenantRejection();
  }

  private void mockTenantRotationAndAuthentication() {

    RotatedRefreshToken rotated =
        new RotatedRefreshToken(USER_ID, REFRESH_TOKEN, TenantContext.tenant(101L));

    when(refreshTokenService.rotateRefreshToken(OLD_REFRESH_TOKEN)).thenReturn(rotated);

    when(authenticatedUserService.load(USER_ID)).thenReturn(AUTHENTICATED_USER);
  }

  private void verifyTenantRejection() {

    InOrder order = inOrder(refreshTokenService, authenticatedUserService, membershipAccess);

    order.verify(refreshTokenService).rotateRefreshToken(OLD_REFRESH_TOKEN);

    order.verify(authenticatedUserService).load(USER_ID);

    order.verify(membershipAccess).requireTenant(USER_ID, 101L);

    order.verify(refreshTokenService).revokeRefreshToken(NEW_REFRESH_TOKEN);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(refreshTokenService, authenticatedUserService, membershipAccess);

    verifyNoInteractions(jwtTokenProvider, refreshTokenCookieFactory);
  }
}
