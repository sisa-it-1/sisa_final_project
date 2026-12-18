package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.IssuedAccessToken;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("会社コンテキスト変更Token発行テスト")
class TenantContextServiceTest {

  private static final Long USER_ID = 42L;
  private static final UUID SID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext FIRST = TenantContext.tenant(101L);
  private static final TenantContext SECOND = TenantContext.tenant(Long.MAX_VALUE);
  private static final String OLD = "A".repeat(43);
  private static final String NEXT = "B".repeat(42) + "A";
  private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
  private static final AuthenticatedUser USER =
      new AuthenticatedUser(USER_ID, "user@example.com", "Sample User", UserStatus.ACTIVE);
  private static final IssuedRefreshToken REFRESH =
      new IssuedRefreshToken(NEXT, SID, NOW, NOW.plusSeconds(60));
  private static final IssuedAccessToken ACCESS =
      new IssuedAccessToken("sample-access-token", NOW, NOW.plusSeconds(900));

  @Mock private TenantContextAccessValidator accessValidator;
  @Mock private RefreshTokenService refreshTokenService;
  @Mock private JwtTokenProvider jwtTokenProvider;
  @Mock private RefreshTokenCookieFactory cookieFactory;
  private TenantContextService service;

  @BeforeEach
  void setUp() {
    service =
        new TenantContextService(
            accessValidator,
            refreshTokenService,
            jwtTokenProvider,
            cookieFactory,
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @ParameterizedTest
  @MethodSource("transitions")
  @DisplayName("所属検証後にRotationし更新後のContextと同じsidでJWTを発行する")
  void issuesTokens(TenantContext current, TenantContext target) {
    AuthenticatedSession session = session(current);
    when(accessValidator.authorize(session, target)).thenReturn(USER);
    when(refreshTokenService.changeTenantContext(OLD, session, target))
        .thenReturn(new RotatedRefreshToken(USER_ID, REFRESH, target));
    AccessTokenContext context = new AccessTokenContext(target, SID);
    when(jwtTokenProvider.issueAccessToken(USER_ID, context)).thenReturn(ACCESS);

    var result = service.issueTokens(OLD, session, target);
    assertThat(result.user()).isSameAs(USER);
    assertThat(result.accessToken()).isSameAs(ACCESS);
    assertThat(result.refreshToken()).isSameAs(REFRESH);
    assertThat(result.tenantContext()).isEqualTo(target);
    assertThat(result.toString()).isEqualTo("IssuedContext[REDACTED]");
    InOrder order = inOrder(accessValidator, refreshTokenService, jwtTokenProvider);
    order.verify(accessValidator).authorize(session, target);
    order.verify(refreshTokenService).changeTenantContext(OLD, session, target);
    order.verify(jwtTokenProvider).issueAccessToken(USER_ID, context);
    verifyNoMoreInteractions(accessValidator, refreshTokenService, jwtTokenProvider);
  }

  static Stream<Arguments> transitions() {
    return Stream.of(
        Arguments.of(ACCOUNT, FIRST),
        Arguments.of(FIRST, SECOND),
        Arguments.of(FIRST, FIRST),
        Arguments.of(FIRST, ACCOUNT),
        Arguments.of(ACCOUNT, ACCOUNT));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "invalid", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAB"})
  @DisplayName("不正なCookieではDBもRedisも参照しない")
  void rejectsInvalidCookie(String token) {
    assertFailure(
        () -> service.issueTokens(token, session(ACCOUNT), FIRST),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
    verifyNoInteractions(accessValidator, refreshTokenService, jwtTokenProvider);
  }

  @Test
  void rejectsNullSession() {
    assertFailure(
        () -> service.issueTokens(OLD, null, FIRST), AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyNoInteractions(accessValidator, refreshTokenService, jwtTokenProvider);
  }

  @Test
  void rejectsNullTarget() {
    assertFailure(
        () -> service.issueTokens(OLD, session(ACCOUNT), null),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyNoInteractions(accessValidator, refreshTokenService, jwtTokenProvider);
  }

  @ParameterizedTest
  @MethodSource("authorizationErrors")
  @DisplayName("所属検証の業務エラーを維持してRotationしない")
  void preservesAuthorizationFailure(ErrorCode code) {
    var session = session(ACCOUNT);
    BusinessException failure = new BusinessException(code);
    when(accessValidator.authorize(session, FIRST)).thenThrow(failure);
    assertThatThrownBy(() -> service.issueTokens(OLD, session, FIRST)).isSameAs(failure);
    verifyNoInteractions(refreshTokenService, jwtTokenProvider);
  }

  static Stream<ErrorCode> authorizationErrors() {
    return Stream.of(
        AuthErrorCode.ACCESS_TOKEN_INVALID,
        OrganizationErrorCode.MEMBERSHIP_REQUIRED,
        OrganizationErrorCode.NOT_FOUND,
        OrganizationErrorCode.FORBIDDEN);
  }

  @Test
  void rejectsAuthorizationInfrastructureFailure() {
    var session = session(ACCOUNT);
    when(accessValidator.authorize(session, FIRST))
        .thenThrow(new IllegalStateException("DB failure"));
    assertFailure(
        () -> service.issueTokens(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyNoInteractions(refreshTokenService, jwtTokenProvider);
  }

  @ParameterizedTest
  @MethodSource("rotationErrors")
  @DisplayName("Rotation失敗を維持してJWT発行も補償失効も行わない")
  void preservesRotationFailure(AuthErrorCode code) {
    var session = authorize();
    BusinessException failure = new BusinessException(code);
    when(refreshTokenService.changeTenantContext(OLD, session, FIRST)).thenThrow(failure);
    assertThatThrownBy(() -> service.issueTokens(OLD, session, FIRST)).isSameAs(failure);
    verify(refreshTokenService).changeTenantContext(OLD, session, FIRST);
    verifyNoMoreInteractions(refreshTokenService);
    verifyNoInteractions(jwtTokenProvider);
  }

  static Stream<AuthErrorCode> rotationErrors() {
    return Stream.of(
        AuthErrorCode.REFRESH_TOKEN_INVALID,
        AuthErrorCode.TENANT_CONTEXT_CONFLICT,
        AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE,
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
  }

  @Test
  void rejectsUnexpectedRotationFailureWithoutRetry() {
    var session = authorize();
    when(refreshTokenService.changeTenantContext(OLD, session, FIRST))
        .thenThrow(new IllegalStateException("uncertain outcome"));
    assertFailure(
        () -> service.issueTokens(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verify(refreshTokenService).changeTenantContext(OLD, session, FIRST);
    verifyNoMoreInteractions(refreshTokenService);
    verifyNoInteractions(jwtTokenProvider);
  }

  @ParameterizedTest
  @MethodSource("untrustedResults")
  @DisplayName("不正なRotation結果から別Familyや旧Tokenを失効させない")
  void rejectsUntrustedRotationResult(RotatedRefreshToken rotated) {
    var session = authorize();
    when(refreshTokenService.changeTenantContext(OLD, session, FIRST)).thenReturn(rotated);
    assertFailure(
        () -> service.issueTokens(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verify(refreshTokenService).changeTenantContext(OLD, session, FIRST);
    verifyNoMoreInteractions(refreshTokenService);
    verifyNoInteractions(jwtTokenProvider);
  }

  static Stream<RotatedRefreshToken> untrustedResults() {
    return Stream.of(
        null,
        new RotatedRefreshToken(43L, REFRESH, FIRST),
        new RotatedRefreshToken(
            USER_ID,
            new IssuedRefreshToken(NEXT, UUID.randomUUID(), NOW, NOW.plusSeconds(60)),
            FIRST),
        new RotatedRefreshToken(
            USER_ID, new IssuedRefreshToken("invalid", SID, NOW, NOW.plusSeconds(60)), FIRST),
        new RotatedRefreshToken(
            USER_ID, new IssuedRefreshToken(OLD, SID, NOW, NOW.plusSeconds(60)), FIRST));
  }

  @Test
  void compensatesKnownFamilyWithWrongContext() {
    var session = authorize();
    when(refreshTokenService.changeTenantContext(OLD, session, FIRST))
        .thenReturn(new RotatedRefreshToken(USER_ID, REFRESH, SECOND));
    assertFailure(
        () -> service.issueTokens(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
    verifyNoInteractions(jwtTokenProvider);
  }

  @ParameterizedTest
  @MethodSource("jwtErrors")
  void compensatesJwtFailure(RuntimeException failure) {
    var session = rotate();
    when(jwtTokenProvider.issueAccessToken(USER_ID, new AccessTokenContext(FIRST, SID)))
        .thenThrow(failure);
    assertFailure(
        () -> service.issueTokens(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
  }

  static Stream<RuntimeException> jwtErrors() {
    return Stream.of(
        new IllegalStateException("signing failed"),
        new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));
  }

  @ParameterizedTest
  @MethodSource("invalidAccessTokens")
  void compensatesInvalidJwtResult(IssuedAccessToken accessToken) {
    var session = rotate();
    when(jwtTokenProvider.issueAccessToken(USER_ID, new AccessTokenContext(FIRST, SID)))
        .thenReturn(accessToken);
    assertFailure(
        () -> service.issueTokens(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
  }

  static Stream<IssuedAccessToken> invalidAccessTokens() {
    return Stream.of(
        null,
        new IssuedAccessToken(null, NOW, NOW.plusSeconds(900)),
        new IssuedAccessToken(" ", NOW, NOW.plusSeconds(900)));
  }

  @Test
  void preservesOriginalFailureWhenCompensationFails() {
    var session = rotate();
    when(jwtTokenProvider.issueAccessToken(any(), any()))
        .thenThrow(new IllegalStateException("signing failed"));
    when(refreshTokenService.revokeRefreshToken(NEXT))
        .thenThrow(new BusinessException(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE));
    assertFailure(
        () -> service.issueTokens(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
  }

  private AuthenticatedSession authorize() {
    var session = session(ACCOUNT);
    when(accessValidator.authorize(session, FIRST)).thenReturn(USER);
    return session;
  }

  private AuthenticatedSession rotate() {
    var session = authorize();
    when(refreshTokenService.changeTenantContext(OLD, session, FIRST))
        .thenReturn(new RotatedRefreshToken(USER_ID, REFRESH, FIRST));
    return session;
  }

  private void verifyCompensation(AuthenticatedSession session) {
    verify(refreshTokenService).changeTenantContext(OLD, session, FIRST);
    verify(refreshTokenService).revokeRefreshToken(NEXT);
    verifyNoMoreInteractions(refreshTokenService);
  }

  private static AuthenticatedSession session(TenantContext context) {
    return new AuthenticatedSession(USER_ID, SID, context);
  }

  private static void assertFailure(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable operation, ErrorCode code) {
    assertThatThrownBy(operation)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
  }
}
