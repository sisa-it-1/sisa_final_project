package com.sisa.domain.auth.controller;

import static com.sisa.domain.auth.controller.TenantContextCookieAssertions.assertRefreshCookie;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.dto.response.RefreshResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.service.AuthenticatedSessionResolver;
import com.sisa.domain.auth.service.RefreshResult;
import com.sisa.domain.auth.service.TenantContextService;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import tools.jackson.databind.ObjectMapper;

@DisplayName("会社コンテキストController単体テスト")
class TenantContextControllerTest {

  private static final Long USER = 42L;
  private static final UUID SID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final String OLD = "A".repeat(43);
  private static final String NEXT = "B" + "A".repeat(42);
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext TENANT = TenantContext.tenant(101L);
  private static final ResponseCookie COOKIE =
      ResponseCookie.from("refresh_token", NEXT)
          .httpOnly(true)
          .secure(true)
          .sameSite("Lax")
          .path("/api/auth")
          .maxAge(Duration.ofSeconds(480))
          .build();

  private final TenantContextService service = mock(TenantContextService.class);
  private final TenantContextController controller =
      new TenantContextController(
          new AuthenticatedSessionResolver(),
          new RefreshTokenCookieResolver(),
          service,
          new ObjectMapper());

  @ParameterizedTest
  @ValueSource(longs = {0L, 101L, 202L})
  @DisplayName("ACCOUNTまたはTENANTから選択先をServiceに渡す")
  void selects(long current) {
    TenantContext source = current == 0L ? ACCOUNT : TenantContext.tenant(current);
    RefreshResult result = stub(source, TENANT);
    var request = request(new Cookie("refresh_token", OLD));
    request.addHeader("X-User-Id", "999");
    request.addHeader("X-Session-Id", UUID.randomUUID().toString());
    request.addParameter("tenantId", "999");
    Instant requestStarted = Instant.now();
    assertResponse(
        controller.select(authentication(source), request, bytes("{\"tenantId\":\"101\"}")),
        result,
        requestStarted);
    verify(service).changeTenantContext(OLD, session(source), TENANT);
    verifyNoMoreInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, 101L})
  @DisplayName("会社解除はACCOUNTへの変更を要求する")
  void clears(long current) {
    TenantContext source = current == 0L ? ACCOUNT : TenantContext.tenant(current);
    RefreshResult result = stub(source, ACCOUNT);
    Instant requestStarted = Instant.now();
    assertResponse(
        controller.clear(
            authentication(source),
            request(new Cookie("refresh_token", OLD)),
            current == 0L ? new byte[0] : null),
        result,
        requestStarted);
    verify(service).changeTenantContext(OLD, session(source), ACCOUNT);
    verifyNoMoreInteractions(service);
  }

  @Test
  @DisplayName("最大Long会社IDを精度損失なく渡す")
  void acceptsMaximumTenantId() {
    TenantContext target = TenantContext.tenant(Long.MAX_VALUE);
    RefreshResult result = stub(ACCOUNT, target);
    Instant requestStarted = Instant.now();
    assertResponse(
        controller.select(
            authentication(ACCOUNT),
            request(new Cookie("refresh_token", OLD)),
            bytes("{\"tenantId\":\"9223372036854775807\"}")),
        result,
        requestStarted);
    verify(service).changeTenantContext(OLD, session(ACCOUNT), target);
    verifyNoMoreInteractions(service);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        "{",
        "{\"tenantId\":\"101\",\"tenantId\":\"202\"}",
        "{\"tenantId\":\"101\"} {}"
      })
  @DisplayName("欠落・壊れたJSON・重複キー・後続JSONを拒否する")
  void rejectsMalformedJson(String body) {
    assertFailure(
        () ->
            controller.select(
                authentication(ACCOUNT), request(new Cookie("refresh_token", OLD)), bytes(body)),
        CommonErrorCode.MALFORMED_JSON);
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "[]",
        "null",
        "\"101\"",
        "{\"other\":\"101\"}",
        "{\"tenantId\":101}",
        "{\"tenantId\":null}",
        "{\"tenantId\":\"001\"}",
        "{\"tenantId\":\"9223372036854775808\"}",
        "{\"tenantId\":\"101\",\"userId\":42}"
      })
  @DisplayName("不正な会社IDおよび未定義フィールドを拒否する")
  void rejectsInvalidRequest(String body) {
    assertFailure(
        () ->
            controller.select(
                authentication(ACCOUNT), request(new Cookie("refresh_token", OLD)), bytes(body)),
        CommonErrorCode.INVALID_REQUEST);
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", " "})
  @DisplayName("解除リクエストにBodyを許可しない")
  void rejectsDeleteBody(String body) {
    assertFailure(
        () ->
            controller.clear(
                authentication(TENANT), request(new Cookie("refresh_token", OLD)), bytes(body)),
        CommonErrorCode.INVALID_REQUEST);
    verifyNoInteractions(service);
  }

  @Test
  @DisplayName("Cookieがない場合にHeaderやQueryで代用しない")
  void rejectsMissingCookie() {
    var request = request();
    request.addHeader("X-Refresh-Token", OLD);
    request.addParameter("refreshToken", OLD);
    assertFailure(
        () -> controller.select(authentication(ACCOUNT), request, bytes("{\"tenantId\":\"101\"}")),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
    verifyNoInteractions(service);
  }

  @Test
  @DisplayName("不正なCookieを拒否する")
  void rejectsInvalidCookie() {
    assertFailure(
        () ->
            controller.clear(
                authentication(TENANT), request(new Cookie("refresh_token", "invalid")), null),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
    verifyNoInteractions(service);
  }

  @Test
  @DisplayName("同名Cookieの重複を拒否する")
  void rejectsDuplicateCookie() {
    assertFailure(
        () ->
            controller.select(
                authentication(ACCOUNT),
                request(new Cookie("refresh_token", OLD), new Cookie("refresh_token", NEXT)),
                bytes("{\"tenantId\":\"101\"}")),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
    verifyNoInteractions(service);
  }

  @Test
  @DisplayName("認証済みSessionが存在しない場合は拒否する")
  void rejectsMissingSession() {
    assertThatThrownBy(
            () -> controller.clear(null, request(new Cookie("refresh_token", OLD)), null))
        .isInstanceOf(BadCredentialsException.class);
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {
        "ACCESS_TOKEN_INVALID",
        "REFRESH_TOKEN_INVALID",
        "REFRESH_TOKEN_UNAVAILABLE",
        "TENANT_CONTEXT_CONFLICT",
        "TENANT_CONTEXT_OPERATION_FAILED"
      })
  @DisplayName("Serviceの認証エラー契約を維持する")
  void preservesAuthError(AuthErrorCode code) {
    when(service.changeTenantContext(OLD, session(ACCOUNT), TENANT))
        .thenThrow(new BusinessException(code));
    assertFailure(
        () ->
            controller.select(
                authentication(ACCOUNT),
                request(new Cookie("refresh_token", OLD)),
                bytes("{\"tenantId\":\"101\"}")),
        code);
    verify(service).changeTenantContext(OLD, session(ACCOUNT), TENANT);
    verifyNoMoreInteractions(service);
  }

  @ParameterizedTest
  @EnumSource(OrganizationErrorCode.class)
  @DisplayName("組織エラー契約を維持する")
  void preservesOrganizationError(OrganizationErrorCode code) {
    when(service.changeTenantContext(OLD, session(ACCOUNT), TENANT))
        .thenThrow(new BusinessException(code));
    assertFailure(
        () ->
            controller.select(
                authentication(ACCOUNT),
                request(new Cookie("refresh_token", OLD)),
                bytes("{\"tenantId\":\"101\"}")),
        code);
    verify(service).changeTenantContext(OLD, session(ACCOUNT), TENANT);
    verifyNoMoreInteractions(service);
  }

  private RefreshResult stub(TenantContext source, TenantContext target) {
    RefreshResult result =
        new RefreshResult(
            new RefreshResponse(
                "new-access-token",
                "Bearer",
                897L,
                new LoginUserResponse(USER, "user@example.com", "Context test", UserStatus.ACTIVE),
                target),
            COOKIE);
    when(service.changeTenantContext(OLD, session(source), target)).thenReturn(result);
    return result;
  }

  private static void assertResponse(
      ResponseEntity<RefreshResponse> response, RefreshResult result, Instant requestStarted) {
    Instant responseReceived = Instant.now();
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
    assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE))
        .singleElement()
        .satisfies(cookie -> assertRefreshCookie(cookie, NEXT, requestStarted, responseReceived));
    assertThat(response.getBody()).isSameAs(result.response());
  }

  private static AuthenticatedSession session(TenantContext source) {
    return new AuthenticatedSession(USER, SID, source);
  }

  private static UsernamePasswordAuthenticationToken authentication(TenantContext source) {
    var user =
        new AuthenticatedUser(USER, "user@example.com", "Context test", UserStatus.ACTIVE, source);
    var authentication = UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
    authentication.setDetails(session(source));
    return authentication;
  }

  private static MockHttpServletRequest request(Cookie... cookies) {
    var request = new MockHttpServletRequest();
    request.setCookies(cookies);
    return request;
  }

  private static byte[] bytes(String body) {
    return body == null ? null : body.getBytes(StandardCharsets.UTF_8);
  }

  private static void assertFailure(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable operation, ErrorCode code) {
    assertThatThrownBy(operation)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
  }
}
