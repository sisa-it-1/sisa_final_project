package com.sisa.domain.auth.controller;

import static com.sisa.domain.auth.controller.TenantContextCookieAssertions.assertRefreshCookie;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.dto.response.RefreshResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthenticatedSessionResolver;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.domain.auth.service.RefreshResult;
import com.sisa.domain.auth.service.TenantContextService;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.AuthRateLimitFilter;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.BearerTokenResolver;
import com.sisa.global.security.ClientIpResolver;
import com.sisa.global.security.CsrfController;
import com.sisa.global.security.CustomAccessDeniedHandler;
import com.sisa.global.security.CustomAuthenticationEntryPoint;
import com.sisa.global.security.SecurityConfig;
import com.sisa.global.security.SecurityErrorResponseWriter;
import com.sisa.global.security.TenantContext;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(controllers = {TenantContextController.class, CsrfController.class})
@ActiveProfiles("test")
@Import({
  SecurityConfig.class,
  SecurityErrorResponseWriter.class,
  CustomAuthenticationEntryPoint.class,
  CustomAccessDeniedHandler.class,
  GlobalExceptionHandler.class,
  AuthRateLimitConfig.class,
  AuthRateLimitFilter.class,
  ClientIpResolver.class,
  BearerTokenResolver.class,
  AuthenticatedSessionResolver.class,
  RefreshTokenCookieResolver.class
})
@DisplayName("会社コンテキストAPI・HTTP Security統合テスト")
class TenantContextHttpSecurityTest {

  private static final String URL = "/api/auth/tenant-context";
  private static final String IP = "192.0.2.134";
  private static final String EMAIL = "tenant-http@example.com";
  private static final String NAME = "会社選択テスト";
  private static final Long USER = 42L;
  private static final UUID SID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final String BEARER = "test.header.signature";
  private static final String ACCESS = "new-test-access-token";
  private static final String OLD = "A".repeat(43);
  private static final String NEXT = "B" + "A".repeat(42);
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext TENANT = TenantContext.tenant(101L);
  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
  private static final ResponseCookie COOKIE =
      ResponseCookie.from("refresh_token", NEXT)
          .httpOnly(true)
          .secure(true)
          .sameSite("Lax")
          .path("/api/auth")
          .maxAge(Duration.ofSeconds(480))
          .build();

  @Autowired private MockMvc mvc;
  @MockitoBean private AuthRateLimitService rateLimit;
  @MockitoBean private AuthenticatedUserService users;
  @MockitoBean private JwtTokenProvider jwt;
  @MockitoBean private TenantContextService service;

  @ParameterizedTest
  @CsvSource({"POST,0,101", "POST,202,101", "POST,101,101", "DELETE,101,0", "DELETE,0,0"})
  @DisplayName("実際のCSRF・JWTフィルターを経由して認証Contextを変更する")
  void changesContext(String method, long current, long targetId) throws Exception {
    TenantContext source = context(current);
    TenantContext target = context(targetId);
    stubAuthentication(source);
    stubSuccess(source, target);
    var req =
        authenticated(method)
            .header("X-User-Id", "999")
            .header("X-Session-Id", "00000000-0000-0000-0000-000000000000")
            .header("X-Refresh-Token", NEXT)
            .param("tenantId", "999")
            .param("userId", "999");
    Instant requestStarted = Instant.now();
    assertSuccess(mvc.perform(req).andExpect(status().isOk()).andReturn(), target, requestStarted);
    var order = inOrder(rateLimit, jwt, users, service);
    order.verify(rateLimit).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, IP);
    order.verify(jwt).verifyAccessToken(BEARER);
    order.verify(users).load(USER);
    order.verify(service).changeTenantContext(OLD, session(source), target);
    verifyNoMoreInteractions(rateLimit, jwt, users, service);
  }

  @Test
  @DisplayName("HTTP JSONで最大Longの会社IDを文字列として維持する")
  void preservesLongMaxValue() throws Exception {
    TenantContext target = TenantContext.tenant(Long.MAX_VALUE);
    stubAuthentication(ACCOUNT);
    stubSuccess(ACCOUNT, target);
    var req = authenticated("POST").content("{\"tenantId\":\"9223372036854775807\"}");
    Instant requestStarted = Instant.now();
    assertSuccess(mvc.perform(req).andExpect(status().isOk()).andReturn(), target, requestStarted);
    verify(service).changeTenantContext(OLD, session(ACCOUNT), target);
    verifyNoMoreInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("Bearerがない場合は他の入力から認証しない")
  void rejectsMissingBearer(String method) throws Exception {
    assertFailure(
        mvc.perform(
                withCsrf(base(method))
                    .cookie(refreshCookie())
                    .param("accessToken", BEARER)
                    .header("X-Access-Token", BEARER))
            .andReturn(),
        401,
        "SECURITY_UNAUTHORIZED");
    verifyNoInteractions(jwt, users, service);
  }

  @ParameterizedTest
  @CsvSource({
    "POST,Basic test",
    "POST,Bearer invalid",
    "DELETE,Basic test",
    "DELETE,Bearer invalid"
  })
  @DisplayName("不正なAuthorization形式を拒否する")
  void rejectsMalformedBearer(String method, String authorization) throws Exception {
    assertFailure(
        mvc.perform(
                withCsrf(base(method))
                    .cookie(refreshCookie())
                    .header(HttpHeaders.AUTHORIZATION, authorization))
            .andReturn(),
        401,
        "AUTH_ACCESS_TOKEN_INVALID");
    verifyNoInteractions(jwt, users, service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("複数Authorizationヘッダーを拒否する")
  void rejectsDuplicateBearer(String method) throws Exception {
    assertFailure(
        mvc.perform(
                withCsrf(base(method))
                    .cookie(refreshCookie())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER, "Bearer " + BEARER))
            .andReturn(),
        401,
        "AUTH_ACCESS_TOKEN_INVALID");
    verifyNoInteractions(jwt, users, service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("検証に失敗したJWTを拒否する")
  void rejectsInvalidJwt(String method) throws Exception {
    when(jwt.verifyAccessToken(BEARER))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));
    assertFailure(mvc.perform(authenticated(method)).andReturn(), 401, "AUTH_ACCESS_TOKEN_INVALID");
    verify(jwt).verifyAccessToken(BEARER);
    verifyNoInteractions(users, service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("認証不可の会員を拒否する")
  void rejectsInactiveUser(String method) throws Exception {
    when(jwt.verifyAccessToken(BEARER)).thenReturn(verified(TENANT));
    when(users.load(USER)).thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));
    assertFailure(mvc.perform(authenticated(method)).andReturn(), 401, "AUTH_ACCESS_TOKEN_INVALID");
    verify(users).load(USER);
    verifyNoInteractions(service);
  }

  @Test
  @DisplayName("JWT会員IDとDB会員IDの不一致はFail Closedとする")
  void rejectsUserIdentityMismatch() throws Exception {
    when(jwt.verifyAccessToken(BEARER)).thenReturn(verified(ACCOUNT));
    when(users.load(USER)).thenReturn(new AuthenticatedUser(99L, EMAIL, NAME, UserStatus.ACTIVE));
    assertFailure(
        mvc.perform(authenticated("POST")).andReturn(), 500, "COMMON_INTERNAL_SERVER_ERROR");
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @CsvSource({"POST,false", "POST,true", "DELETE,false", "DELETE,true"})
  @DisplayName("CSRF欠落または不正なHeaderをJWT検証前に拒否する")
  void rejectsCsrf(String method, boolean invalid) throws Exception {
    var req =
        base(method).cookie(refreshCookie()).header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER);
    if (invalid) {
      CsrfPair csrf = issueCsrf();
      req.cookie(csrf.cookie()).header("X-XSRF-TOKEN", "invalid-csrf");
    }
    assertFailure(mvc.perform(req).andReturn(), 403, "SECURITY_ACCESS_DENIED");
    verify(rateLimit).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, IP);
    verifyNoInteractions(jwt, users, service);
  }

  @ParameterizedTest
  @CsvSource({
    "POST,missing",
    "POST,invalid",
    "POST,duplicate",
    "DELETE,missing",
    "DELETE,invalid",
    "DELETE,duplicate"
  })
  @DisplayName("Refresh Cookieの欠落・不正・重複を拒否する")
  void rejectsCookie(String method, String variant) throws Exception {
    stubAuthentication(ACCOUNT);
    var req =
        withCsrf(base(method))
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER)
            .header("X-Refresh-Token", OLD)
            .param("refreshToken", OLD);
    switch (variant) {
      case "invalid" -> req.cookie(new Cookie("refresh_token", "invalid"));
      case "duplicate" -> req.cookie(refreshCookie(), new Cookie("refresh_token", NEXT));
      case "missing" -> {}
      default -> throw new AssertionError(variant);
    }
    assertFailure(mvc.perform(req).andReturn(), 401, "AUTH_REFRESH_TOKEN_INVALID");
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "{",
        "{\"tenantId\":\"101\",\"tenantId\":\"202\"}",
        "{\"tenantId\":\"101\"} {}"
      })
  @DisplayName("HTTPで欠落・破損・重複キー・後続JSONを拒否する")
  void rejectsMalformedJson(String body) throws Exception {
    stubAuthentication(ACCOUNT);
    assertFailure(
        mvc.perform(authenticated("POST").content(body)).andReturn(), 400, "COMMON_MALFORMED_JSON");
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"tenantId\":101}",
        "{\"tenantId\":\"101\",\"userId\":42}",
        "{\"tenantId\":\"9223372036854775808\"}"
      })
  @DisplayName("HTTPで会社IDの型・範囲・未定義フィールドを検証する")
  void rejectsInvalidJson(String body) throws Exception {
    stubAuthentication(ACCOUNT);
    assertFailure(
        mvc.perform(authenticated("POST").content(body)).andReturn(),
        400,
        "COMMON_INVALID_REQUEST");
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"tenantId\":\"101\"}"})
  @DisplayName("会社解除はBodyを受け入れない")
  void rejectsDeleteBody(String body) throws Exception {
    stubAuthentication(TENANT);
    assertFailure(
        mvc.perform(authenticated("DELETE").contentType(MediaType.APPLICATION_JSON).content(body))
            .andReturn(),
        400,
        "COMMON_INVALID_REQUEST");
    verifyNoInteractions(service);
  }

  @Test
  @DisplayName("POSTの非JSON Content-Typeを拒否する")
  void rejectsUnsupportedContentType() throws Exception {
    stubAuthentication(ACCOUNT);
    assertFailure(
        mvc.perform(authenticated("POST").contentType(MediaType.TEXT_PLAIN)).andReturn(),
        415,
        "COMMON_HTTP_415");
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @CsvSource({
    "ACCESS_TOKEN_INVALID,401,AUTH_ACCESS_TOKEN_INVALID",
    "REFRESH_TOKEN_INVALID,401,AUTH_REFRESH_TOKEN_INVALID",
    "REFRESH_TOKEN_UNAVAILABLE,503,AUTH_REFRESH_TOKEN_UNAVAILABLE",
    "TENANT_CONTEXT_CONFLICT,409,AUTH_TENANT_CONTEXT_CONFLICT",
    "TENANT_CONTEXT_OPERATION_FAILED,500,AUTH_TENANT_CONTEXT_OPERATION_FAILED",
    "MEMBERSHIP_REQUIRED,403,ORG_MEMBERSHIP_REQUIRED",
    "NOT_FOUND,404,ORG_NOT_FOUND",
    "FORBIDDEN,403,ORG_FORBIDDEN"
  })
  @DisplayName("Serviceのエラー契約を維持しTokenを配送しない")
  void preservesServiceErrors(String name, int httpStatus, String code) throws Exception {
    stubAuthentication(ACCOUNT);
    ErrorCode error =
        code.startsWith("ORG_") ? OrganizationErrorCode.valueOf(name) : AuthErrorCode.valueOf(name);
    when(service.changeTenantContext(OLD, session(ACCOUNT), TENANT))
        .thenThrow(new BusinessException(error));
    assertFailure(mvc.perform(authenticated("POST")).andReturn(), httpStatus, code);
    verify(service).changeTenantContext(OLD, session(ACCOUNT), TENANT);
    verifyNoMoreInteractions(service);
  }

  @ParameterizedTest
  @CsvSource({"POST,true", "DELETE,false"})
  @DisplayName("有効なCSRFを持つリクエストもRate Limiting障害時は認証処理に到達しない")
  void rejectsRateLimit(String method, boolean exceeded) throws Exception {
    if (exceeded) {
      doThrow(new AuthRateLimitExceededException(30L))
          .when(rateLimit)
          .checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, IP);
    } else {
      doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
          .when(rateLimit)
          .checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, IP);
    }
    MvcResult result = mvc.perform(authenticated(method)).andReturn();
    assertFailure(
        result,
        exceeded ? 429 : 503,
        exceeded ? "AUTH_RATE_LIMIT_EXCEEDED" : "AUTH_RATE_LIMIT_UNAVAILABLE");
    if (exceeded) {
      header().string(HttpHeaders.RETRY_AFTER, "30").match(result);
    } else {
      header().doesNotExist(HttpHeaders.RETRY_AFTER).match(result);
    }
    verify(rateLimit).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, IP);
    verifyNoInteractions(jwt, users, service);
  }

  @ParameterizedTest
  @CsvSource({"POST,true", "POST,false", "DELETE,true", "DELETE,false"})
  @DisplayName("CSRF CookieまたはHeaderの片方だけでは変更できない")
  void rejectsIncompleteCsrfPair(String method, boolean cookieOnly) throws Exception {
    CsrfPair csrf = issueCsrf();
    var req =
        base(method).cookie(refreshCookie()).header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER);
    if (cookieOnly) {
      req.cookie(csrf.cookie());
    } else {
      req.header("X-XSRF-TOKEN", csrf.token());
    }
    assertFailure(mvc.perform(req).andReturn(), 403, "SECURITY_ACCESS_DENIED");
    verify(rateLimit).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, IP);
    verifyNoInteractions(jwt, users, service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("別のCSRF Cookieに対応するHeaderを拒否する")
  void rejectsMismatchedCsrfPair(String method) throws Exception {
    CsrfPair first = issueCsrf();
    CsrfPair second = issueCsrf();
    assertThat(first.cookie().getValue()).isNotEqualTo(second.cookie().getValue());
    var req =
        base(method)
            .cookie(refreshCookie(), first.cookie())
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER)
            .header("X-XSRF-TOKEN", second.token());
    assertFailure(mvc.perform(req).andReturn(), 403, "SECURITY_ACCESS_DENIED");
    verify(rateLimit).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, IP);
    verifyNoInteractions(jwt, users, service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("JWT検証基盤の障害時は後続処理を実行しない")
  void rejectsJwtValidationFailure(String method) throws Exception {
    when(jwt.verifyAccessToken(BEARER))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_VALIDATION_FAILED));
    assertFailure(
        mvc.perform(authenticated(method)).andReturn(), 500, "AUTH_ACCESS_TOKEN_VALIDATION_FAILED");
    verify(jwt).verifyAccessToken(BEARER);
    verifyNoInteractions(users, service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("JWT検証の想定外の障害時もFail Closedとする")
  void rejectsUnexpectedJwtFailure(String method) throws Exception {
    when(jwt.verifyAccessToken(BEARER)).thenThrow(new IllegalStateException("test failure"));
    assertFailure(
        mvc.perform(authenticated(method)).andReturn(), 500, "COMMON_INTERNAL_SERVER_ERROR");
    verify(jwt).verifyAccessToken(BEARER);
    verifyNoInteractions(users, service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("会員情報の取得障害時はContextを変更しない")
  void rejectsUserLookupFailure(String method) throws Exception {
    when(jwt.verifyAccessToken(BEARER)).thenReturn(verified(TENANT));
    when(users.load(USER))
        .thenThrow(
            new BusinessException(com.sisa.global.error.CommonErrorCode.INTERNAL_SERVER_ERROR));
    assertFailure(
        mvc.perform(authenticated(method)).andReturn(), 500, "COMMON_INTERNAL_SERVER_ERROR");
    verify(users).load(USER);
    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @CsvSource({
    "ACCESS_TOKEN_INVALID,401,AUTH_ACCESS_TOKEN_INVALID",
    "REFRESH_TOKEN_INVALID,401,AUTH_REFRESH_TOKEN_INVALID",
    "REFRESH_TOKEN_UNAVAILABLE,503,AUTH_REFRESH_TOKEN_UNAVAILABLE",
    "TENANT_CONTEXT_CONFLICT,409,AUTH_TENANT_CONTEXT_CONFLICT",
    "TENANT_CONTEXT_OPERATION_FAILED,500,AUTH_TENANT_CONTEXT_OPERATION_FAILED"
  })
  @DisplayName("会社解除でもServiceのエラー契約を維持する")
  void preservesClearServiceErrors(AuthErrorCode error, int httpStatus, String code)
      throws Exception {
    stubAuthentication(TENANT);
    when(service.changeTenantContext(OLD, session(TENANT), ACCOUNT))
        .thenThrow(new BusinessException(error));
    assertFailure(mvc.perform(authenticated("DELETE")).andReturn(), httpStatus, code);
    verify(service).changeTenantContext(OLD, session(TENANT), ACCOUNT);
    verifyNoMoreInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"GET", "PUT", "PATCH"})
  @DisplayName("TENANT認証済みでも未対応のHTTPメソッドを許可しない")
  void rejectsUnsupportedAuthenticatedMethods(String method) throws Exception {
    stubAuthentication(TENANT);
    assertFailure(mvc.perform(authenticated(method)).andReturn(), 405, "COMMON_METHOD_NOT_ALLOWED");
    verify(jwt).verifyAccessToken(BEARER);
    verify(users).load(USER);
    verifyNoInteractions(rateLimit, service);
  }

  private static TenantContext context(long id) {
    return id == 0L ? ACCOUNT : TenantContext.tenant(id);
  }

  private static AuthenticatedSession session(TenantContext source) {
    return new AuthenticatedSession(USER, SID, source);
  }

  private static VerifiedAccessToken verified(TenantContext source) {
    return new VerifiedAccessToken(
        USER, "test-jti", NOW, NOW.plusSeconds(900), new AccessTokenContext(source, SID));
  }

  private void stubAuthentication(TenantContext source) {
    when(jwt.verifyAccessToken(BEARER)).thenReturn(verified(source));
    when(users.load(USER)).thenReturn(new AuthenticatedUser(USER, EMAIL, NAME, UserStatus.ACTIVE));
  }

  private void stubSuccess(TenantContext source, TenantContext target) {
    var user = new LoginUserResponse(USER, EMAIL, NAME, UserStatus.ACTIVE);
    var response = new RefreshResponse(ACCESS, "Bearer", 899L, user, target);
    when(service.changeTenantContext(OLD, session(source), target))
        .thenReturn(new RefreshResult(response, COOKIE));
  }

  private static Cookie refreshCookie() {
    return new Cookie("refresh_token", OLD);
  }

  private static MockHttpServletRequestBuilder base(String method) {
    var req =
        request(HttpMethod.valueOf(method), URL)
            .with(
                r -> {
                  r.setRemoteAddr(IP);
                  return r;
                });
    if ("POST".equals(method)) {
      req.contentType(MediaType.APPLICATION_JSON).content("{\"tenantId\":\"101\"}");
    }
    return req;
  }

  private MockHttpServletRequestBuilder authenticated(String method) throws Exception {
    return withCsrf(base(method))
        .cookie(refreshCookie())
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER);
  }

  private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder req)
      throws Exception {
    CsrfPair csrf = issueCsrf();
    return req.cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token());
  }

  private CsrfPair issueCsrf() throws Exception {
    MvcResult result =
        mvc.perform(get("/api/auth/csrf"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
            .andReturn();
    Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    assertThat(cookie).isNotNull();
    assertThat(token).isNotBlank();
    return new CsrfPair(cookie, token);
  }

  private record CsrfPair(Cookie cookie, String token) {}

  private static void assertSuccess(MvcResult result, TenantContext target, Instant requestStarted)
      throws Exception {
    Instant responseReceived = Instant.now();
    content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON).match(result);
    header().string(HttpHeaders.CACHE_CONTROL, "no-store").match(result);
    jsonPath("$.accessToken").value(ACCESS).match(result);
    jsonPath("$.tokenType").value("Bearer").match(result);
    jsonPath("$.expiresIn").value(899).match(result);
    jsonPath("$.scope").value(target.scope().name()).match(result);
    jsonPath("$.tenantId").hasJsonPath().match(result);
    if (target.tenantId() == null) {
      jsonPath("$.tenantId").value(nullValue()).match(result);
    } else {
      jsonPath("$.tenantId").value(target.tenantId().toString()).match(result);
    }
    jsonPath("$.user.userId").value(USER).match(result);
    jsonPath("$.user.email").value(EMAIL).match(result);
    jsonPath("$.user.displayName").value(NAME).match(result);
    jsonPath("$.user.status").value("ACTIVE").match(result);
    String body = result.getResponse().getContentAsString();
    Map<String, Object> fields = JsonPath.read(body, "$");
    assertThat(fields)
        .containsOnlyKeys("accessToken", "tokenType", "expiresIn", "user", "scope", "tenantId");
    Map<String, Object> user = JsonPath.read(body, "$.user");
    assertThat(user).containsOnlyKeys("userId", "email", "displayName", "status");
    assertThat(body).doesNotContain(OLD, NEXT, SID.toString());
    assertThat(
            result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(value -> value.startsWith("refresh_token=")))
        .singleElement()
        .satisfies(cookie -> assertRefreshCookie(cookie, NEXT, requestStarted, responseReceived));
  }

  private static void assertFailure(MvcResult result, int httpStatus, String code)
      throws Exception {
    status().is(httpStatus).match(result);
    content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON).match(result);
    jsonPath("$.code").value(code).match(result);
    jsonPath("$.accessToken").doesNotHaveJsonPath().match(result);
    jsonPath("$.refreshToken").doesNotHaveJsonPath().match(result);
    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .noneMatch(value -> value.startsWith("refresh_token="));
    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(OLD, NEXT, ACCESS, BEARER, SID.toString());
  }
}
