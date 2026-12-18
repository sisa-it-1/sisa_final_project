package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.LoginCookieProperties;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseCookie;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@ExtendWith(MockitoExtension.class)
@DisplayName("会社コンテキスト変更Service応答・Cookieテスト")
class TenantContextResponseServiceTest {

  private static final Long USER_ID = 42L;
  private static final UUID SID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext FIRST = TenantContext.tenant(101L);
  private static final TenantContext SECOND = TenantContext.tenant(Long.MAX_VALUE);
  private static final String OLD = "A".repeat(43);
  private static final String NEXT = "B".repeat(42) + "A";
  private static final Instant ISSUED = Instant.parse("2026-12-17T12:00:00Z");
  private static final Instant NOW = ISSUED.plusMillis(1500);
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final AuthenticatedUser USER =
      new AuthenticatedUser(USER_ID, "user@example.com", "Sample User", UserStatus.ACTIVE);
  private static final IssuedRefreshToken REFRESH =
      new IssuedRefreshToken(NEXT, SID, ISSUED, ISSUED.plusSeconds(60));
  private static final IssuedAccessToken ACCESS =
      new IssuedAccessToken("sample-access-token", ISSUED, ISSUED.plusSeconds(900));

  @Mock private TenantContextAccessValidator accessValidator;
  @Mock private RefreshTokenService refreshTokenService;
  @Mock private JwtTokenProvider jwtTokenProvider;
  @Mock private RefreshTokenCookieFactory cookieFactory;
  private TenantContextService service;

  @BeforeEach
  void setUp() {
    service =
        new TenantContextService(
            accessValidator, refreshTokenService, jwtTokenProvider, cookieFactory, CLOCK);
  }

  @ParameterizedTest
  @MethodSource("transitions")
  @DisplayName("更新したContext・会員情報・残存有効期間・新Cookieを返す")
  void returnsResponse(TenantContext current, TenantContext target, String tenantId) {
    var session = prepare(current, target, ACCESS);
    var cookie = realCookie(true);
    when(cookieFactory.create(REFRESH)).thenReturn(cookie);
    RefreshResult result = service.changeTenantContext(OLD, session, target);
    assertThat(result.response().accessToken()).isEqualTo(ACCESS.tokenValue());
    assertThat(result.response().tokenType()).isEqualTo("Bearer");
    assertThat(result.response().expiresIn()).isEqualTo(898L);
    assertThat(result.response().user())
        .isEqualTo(new LoginUserResponse(USER_ID, USER.email(), USER.displayName(), USER.status()));
    assertThat(result.response().tenantContext()).isEqualTo(target);
    assertThat(result.response().scope()).isEqualTo(target.scope());
    assertThat(result.response().tenantId()).isEqualTo(tenantId);
    assertThat(result.refreshTokenCookie()).isSameAs(cookie);
    assertThat(cookie.getValue()).isEqualTo(NEXT);
    assertThat(cookie.getMaxAge().toSeconds()).isEqualTo(58L);
    assertThat(cookie.getName()).isEqualTo("refresh_token");
    assertThat(cookie.getPath()).isEqualTo("/api/auth");
    assertThat(cookie.getSameSite()).isEqualTo("Lax");
    assertThat(cookie.isHttpOnly()).isTrue();
    assertThat(cookie.isSecure()).isTrue();
    assertThat(result.toString()).isEqualTo("RefreshResult[REDACTED]");
    InOrder order = inOrder(accessValidator, refreshTokenService, jwtTokenProvider, cookieFactory);
    order.verify(accessValidator).authorize(session, target);
    order.verify(refreshTokenService).changeTenantContext(OLD, session, target);
    order.verify(jwtTokenProvider).issueAccessToken(USER_ID, new AccessTokenContext(target, SID));
    order.verify(cookieFactory).create(REFRESH);
    verifyNoMoreInteractions(accessValidator, refreshTokenService, jwtTokenProvider, cookieFactory);
  }

  static Stream<Arguments> transitions() {
    return Stream.of(
        Arguments.of(ACCOUNT, FIRST, "101"),
        Arguments.of(FIRST, SECOND, Long.toString(Long.MAX_VALUE)),
        Arguments.of(FIRST, FIRST, "101"),
        Arguments.of(FIRST, ACCOUNT, null),
        Arguments.of(ACCOUNT, ACCOUNT, null));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("既存Cookie FactoryのSecure設定を維持する")
  void preservesCookieSecurity(boolean secure) {
    var session = prepare(ACCOUNT, FIRST, ACCESS);
    when(cookieFactory.create(REFRESH)).thenReturn(realCookie(secure));
    assertThat(service.changeTenantContext(OLD, session, FIRST).refreshTokenCookie().isSecure())
        .isEqualTo(secure);
    verify(refreshTokenService).changeTenantContext(OLD, session, FIRST);
    verifyNoMoreInteractions(refreshTokenService);
  }

  @ParameterizedTest
  @MethodSource("cookieErrors")
  void compensatesCookieFailure(RuntimeException failure) {
    var session = prepare(ACCOUNT, FIRST, ACCESS);
    when(cookieFactory.create(REFRESH)).thenThrow(failure);
    assertFailure(
        () -> service.changeTenantContext(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
  }

  static Stream<RuntimeException> cookieErrors() {
    return Stream.of(
        new IllegalStateException("cookie failed"),
        new BusinessException(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE));
  }

  @Test
  void compensatesMissingCookie() {
    var session = prepare(ACCOUNT, FIRST, ACCESS);
    when(cookieFactory.create(REFRESH)).thenReturn(null);
    assertFailure(
        () -> service.changeTenantContext(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
  }

  @ParameterizedTest
  @MethodSource("invalidAccessTimes")
  @DisplayName("有効期間が不正なAccess Tokenを配送せず補償失効する")
  void compensatesInvalidAccessLifetime(IssuedAccessToken token) {
    var session = prepare(ACCOUNT, FIRST, token);
    when(cookieFactory.create(REFRESH)).thenReturn(realCookie(true));
    assertFailure(
        () -> service.changeTenantContext(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
  }

  static Stream<IssuedAccessToken> invalidAccessTimes() {
    return Stream.of(
        new IssuedAccessToken("jwt", ISSUED, NOW),
        new IssuedAccessToken("jwt", ISSUED, NOW.plusMillis(999)),
        new IssuedAccessToken("jwt", NOW.plusMillis(1), NOW.plusSeconds(900)),
        new IssuedAccessToken("jwt", null, NOW.plusSeconds(900)),
        new IssuedAccessToken("jwt", ISSUED, null));
  }

  @Test
  void compensatesActualExpiredRefreshCookie() {
    var session = session(ACCOUNT);
    var expired = new IssuedRefreshToken(NEXT, SID, ISSUED.minusSeconds(60), NOW);
    when(accessValidator.authorize(session, FIRST)).thenReturn(USER);
    when(refreshTokenService.changeTenantContext(OLD, session, FIRST))
        .thenReturn(new RotatedRefreshToken(USER_ID, expired, FIRST));
    when(jwtTokenProvider.issueAccessToken(USER_ID, new AccessTokenContext(FIRST, SID)))
        .thenReturn(ACCESS);
    when(cookieFactory.create(expired))
        .thenAnswer(
            invocation ->
                new RefreshTokenCookieFactory(new LoginCookieProperties(true), CLOCK)
                    .create(expired));
    assertFailure(
        () -> service.changeTenantContext(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
  }

  @Test
  void preservesFailureWhenCleanupThrows() {
    var session = prepare(ACCOUNT, FIRST, ACCESS);
    when(cookieFactory.create(REFRESH)).thenThrow(new IllegalStateException("cookie failure"));
    when(refreshTokenService.revokeRefreshToken(NEXT))
        .thenThrow(new BusinessException(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE));
    assertFailure(
        () -> service.changeTenantContext(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
  }

  @ParameterizedTest
  @MethodSource("rotationErrors")
  void preservesRotationErrorsWithoutCookieOrCleanup(AuthErrorCode code) {
    var session = session(ACCOUNT);
    when(accessValidator.authorize(session, FIRST)).thenReturn(USER);
    var failure = new BusinessException(code);
    when(refreshTokenService.changeTenantContext(OLD, session, FIRST)).thenThrow(failure);
    assertThatThrownBy(() -> service.changeTenantContext(OLD, session, FIRST)).isSameAs(failure);
    verify(refreshTokenService).changeTenantContext(OLD, session, FIRST);
    verifyNoMoreInteractions(refreshTokenService);
    verifyNoInteractions(jwtTokenProvider, cookieFactory);
  }

  static Stream<AuthErrorCode> rotationErrors() {
    return Stream.of(
        AuthErrorCode.REFRESH_TOKEN_INVALID,
        AuthErrorCode.TENANT_CONTEXT_CONFLICT,
        AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE,
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
  }

  @Test
  void preservesMembershipErrorWithoutRotation() {
    var session = session(ACCOUNT);
    var failure = new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    when(accessValidator.authorize(session, FIRST)).thenThrow(failure);
    assertThatThrownBy(() -> service.changeTenantContext(OLD, session, FIRST)).isSameAs(failure);
    verifyNoInteractions(refreshTokenService, jwtTokenProvider, cookieFactory);
  }

  @Test
  void jwtFailureIsCompensatedOnlyOnce() {
    var session = session(ACCOUNT);
    when(accessValidator.authorize(session, FIRST)).thenReturn(USER);
    when(refreshTokenService.changeTenantContext(OLD, session, FIRST))
        .thenReturn(new RotatedRefreshToken(USER_ID, REFRESH, FIRST));
    when(jwtTokenProvider.issueAccessToken(USER_ID, new AccessTokenContext(FIRST, SID)))
        .thenThrow(new IllegalStateException("signing failure"));
    assertFailure(
        () -> service.changeTenantContext(OLD, session, FIRST),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyCompensation(session);
    verifyNoInteractions(cookieFactory);
  }

  @Test
  void rejectsInvalidCookieBeforeAuthorization() {
    assertFailure(
        () -> service.changeTenantContext("invalid", session(ACCOUNT), FIRST),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
    verifyNoInteractions(accessValidator, refreshTokenService, jwtTokenProvider, cookieFactory);
  }

  @Test
  void declaresNoEnclosingTransaction() throws NoSuchMethodException {
    var method =
        TenantContextService.class.getMethod(
            "changeTenantContext", String.class, AuthenticatedSession.class, TenantContext.class);
    assertThat(method.getAnnotation(Transactional.class).propagation())
        .isEqualTo(Propagation.NEVER);
  }

  private AuthenticatedSession prepare(
      TenantContext current, TenantContext target, IssuedAccessToken token) {
    var session = session(current);
    when(accessValidator.authorize(session, target)).thenReturn(USER);
    when(refreshTokenService.changeTenantContext(OLD, session, target))
        .thenReturn(new RotatedRefreshToken(USER_ID, REFRESH, target));
    when(jwtTokenProvider.issueAccessToken(USER_ID, new AccessTokenContext(target, SID)))
        .thenReturn(token);
    return session;
  }

  private void verifyCompensation(AuthenticatedSession session) {
    InOrder order = inOrder(refreshTokenService);
    order.verify(refreshTokenService).changeTenantContext(OLD, session, FIRST);
    order.verify(refreshTokenService).revokeRefreshToken(NEXT);
    verifyNoMoreInteractions(refreshTokenService);
  }

  private static ResponseCookie realCookie(boolean secure) {
    return new RefreshTokenCookieFactory(new LoginCookieProperties(secure), CLOCK).create(REFRESH);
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
