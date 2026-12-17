package com.sisa.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthService;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.domain.auth.service.LoginService;
import com.sisa.domain.auth.service.LogoutService;
import com.sisa.domain.auth.service.RefreshService;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.*;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(controllers = {AuthController.class, CsrfController.class})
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
  RefreshTokenCookieResolver.class
})
@DisplayName("ログアウトAPI・Securityテスト")
class LogoutControllerTest {

  private static final String LOGOUT_URL = "/api/auth/logout";

  private static final String CSRF_URL = "/api/auth/csrf";

  private static final String COOKIE_NAME = "refresh_token";

  private static final String CSRF_COOKIE_NAME = "XSRF-TOKEN";

  private static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

  private static final String CLIENT_IP = "192.0.2.50";

  private static final String TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String OTHER_TOKEN_VALUE = "A".repeat(43);

  private static final ResponseCookie DELETION_COOKIE =
      ResponseCookie.from(COOKIE_NAME, "")
          .httpOnly(true)
          .secure(true)
          .sameSite("Lax")
          .path("/api/auth")
          .maxAge(Duration.ZERO)
          .build();

  @Autowired private MockMvc mockMvc;

  @MockitoBean private AuthService authService;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  @MockitoBean private LoginService loginService;

  @MockitoBean private RefreshService refreshService;

  @MockitoBean private LogoutService logoutService;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"Bearer invalid-token", "Basic invalid"})
  @DisplayName("Access Tokenに依存せずログアウトできる")
  void logsOutWithoutAccessToken(String authorization) throws Exception {

    when(logoutService.logout(any(HttpServletRequest.class))).thenReturn(DELETION_COOKIE);

    MockHttpServletRequestBuilder request =
        createRequestWithCsrf().cookie(new Cookie(COOKIE_NAME, TOKEN_VALUE));

    if (authorization != null) {

      request.header(HttpHeaders.AUTHORIZATION, authorization);
    }

    MvcResult result =
        mockMvc
            .perform(request)
            .andExpect(status().isNoContent())
            .andExpect(content().string(""))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andReturn();

    assertDeletionCookie(result);

    assertThat(result.getRequest().getSession(false)).isNull();

    ArgumentCaptor<HttpServletRequest> requestCaptor =
        ArgumentCaptor.forClass(HttpServletRequest.class);

    InOrder order = inOrder(authRateLimitService, logoutService);

    order.verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.LOGOUT, CLIENT_IP);

    order.verify(logoutService).logout(requestCaptor.capture());

    assertThat(requestCaptor.getValue().getCookies())
        .filteredOn(cookie -> COOKIE_NAME.equals(cookie.getName()))
        .singleElement()
        .satisfies(cookie -> assertThat(cookie.getValue()).isEqualTo(TOKEN_VALUE));

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(authRateLimitService, logoutService);

    verifyNoOtherAuthenticationProcessing();
  }

  @ParameterizedTest
  @ValueSource(strings = {"MISSING", "INVALID", "DUPLICATE"})
  @DisplayName("Cookieの状態にかかわらずLogout Serviceに処理を委譲する")
  void delegatesCookieHandlingToLogoutService(String scenario) throws Exception {

    when(logoutService.logout(any(HttpServletRequest.class))).thenReturn(DELETION_COOKIE);

    MockHttpServletRequestBuilder request = createRequestWithCsrf();

    switch (scenario) {
      case "MISSING" ->
          request
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN_VALUE)
              .header("X-Refresh-Token", TOKEN_VALUE)
              .param("refreshToken", TOKEN_VALUE)
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"refreshToken\":\"" + TOKEN_VALUE + "\"}");

      case "INVALID" -> request.cookie(new Cookie(COOKIE_NAME, "invalid-token"));

      case "DUPLICATE" ->
          request.cookie(
              new Cookie(COOKIE_NAME, TOKEN_VALUE), new Cookie(COOKIE_NAME, OTHER_TOKEN_VALUE));

      default -> throw new IllegalArgumentException("Unsupported Cookie scenario.");
    }

    MvcResult result =
        mockMvc
            .perform(request)
            .andExpect(status().isNoContent())
            .andExpect(content().string(""))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andReturn();

    assertDeletionCookie(result);

    ArgumentCaptor<HttpServletRequest> requestCaptor =
        ArgumentCaptor.forClass(HttpServletRequest.class);

    InOrder order = inOrder(authRateLimitService, logoutService);

    order.verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.LOGOUT, CLIENT_IP);

    order.verify(logoutService).logout(requestCaptor.capture());

    Cookie[] cookies = requestCaptor.getValue().getCookies();

    switch (scenario) {
      case "MISSING" ->
          assertThat(cookies).noneMatch(cookie -> COOKIE_NAME.equals(cookie.getName()));

      case "INVALID" ->
          assertThat(cookies)
              .filteredOn(cookie -> COOKIE_NAME.equals(cookie.getName()))
              .singleElement()
              .satisfies(cookie -> assertThat(cookie.getValue()).isEqualTo("invalid-token"));

      case "DUPLICATE" ->
          assertThat(cookies)
              .filteredOn(cookie -> COOKIE_NAME.equals(cookie.getName()))
              .extracting(Cookie::getValue)
              .containsExactlyInAnyOrder(TOKEN_VALUE, OTHER_TOKEN_VALUE);

      default -> throw new IllegalArgumentException("Unsupported Cookie scenario.");
    }

    verifyNoMoreInteractions(authRateLimitService, logoutService);

    verifyNoOtherAuthenticationProcessing();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "MISSING_BOTH",
        "MISSING_COOKIE",
        "MISSING_HEADER",
        "INVALID_HEADER",
        "MISMATCHED_HEADER"
      })
  @DisplayName("CSRF CookieまたはHeaderが欠落・不正な場合はログアウトを拒否する")
  void rejectsInvalidCsrfToken(String scenario) throws Exception {

    MockHttpServletRequestBuilder request =
        createRequest().cookie(new Cookie(COOKIE_NAME, TOKEN_VALUE));

    if (!"MISSING_BOTH".equals(scenario)) {

      CsrfPair csrfPair = issueCsrfToken();

      switch (scenario) {
        case "MISSING_COOKIE" -> request.header(CSRF_HEADER_NAME, csrfPair.token());

        case "MISSING_HEADER" -> request.cookie(csrfPair.cookie());

        case "INVALID_HEADER" ->
            request.cookie(csrfPair.cookie()).header(CSRF_HEADER_NAME, "invalid-csrf-token");

        case "MISMATCHED_HEADER" -> {
          CsrfPair anotherPair = issueCsrfToken();

          assertThat(csrfPair.cookie().getValue()).isNotEqualTo(anotherPair.cookie().getValue());

          request.cookie(csrfPair.cookie()).header(CSRF_HEADER_NAME, anotherPair.token());
        }

        default -> throw new IllegalArgumentException("Unsupported CSRF scenario.");
      }
    }

    mockMvc
        .perform(request)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(LogoutControllerTest::assertNoDeletionCookie);

    verifyIpRateLimit();

    verifyNoInteractions(logoutService);

    verifyNoOtherAuthenticationProcessing();
  }

  @ParameterizedTest
  @CsvSource({
    "REFRESH_TOKEN_UNAVAILABLE, 503, AUTH_REFRESH_TOKEN_UNAVAILABLE",
    "REFRESH_TOKEN_OPERATION_FAILED, 500, AUTH_REFRESH_TOKEN_OPERATION_FAILED",
    "LOGOUT_OPERATION_FAILED, 500, AUTH_LOGOUT_OPERATION_FAILED"
  })
  @DisplayName("Logout Serviceのエラーを維持しCookieを削除しない")
  void preservesLogoutServiceError(AuthErrorCode errorCode, int httpStatus, String responseCode)
      throws Exception {

    when(logoutService.logout(any(HttpServletRequest.class)))
        .thenThrow(new BusinessException(errorCode));

    mockMvc
        .perform(createRequestWithCsrf().cookie(new Cookie(COOKIE_NAME, TOKEN_VALUE)))
        .andExpect(status().is(httpStatus))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(httpStatus))
        .andExpect(jsonPath("$.code").value(responseCode))
        .andExpect(LogoutControllerTest::assertNoDeletionCookie);

    verifyIpRateLimit();

    verify(logoutService).logout(any(HttpServletRequest.class));

    verifyNoMoreInteractions(logoutService);

    verifyNoOtherAuthenticationProcessing();
  }

  @Test
  @DisplayName("IP制限超過時はCSRF検証より先に429を返す")
  void rejectsRateLimitedRequestBeforeCsrf() throws Exception {

    doThrow(new AuthRateLimitExceededException(45L))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.LOGOUT, CLIENT_IP);

    mockMvc
        .perform(createRequest().cookie(new Cookie(COOKIE_NAME, TOKEN_VALUE)))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "45"))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(LogoutControllerTest::assertNoDeletionCookie);

    verifyIpRateLimit();

    verifyNoInteractions(logoutService);

    verifyNoOtherAuthenticationProcessing();
  }

  @Test
  @DisplayName("IP制限基盤の障害時は503を返しCookieを削除しない")
  void rejectsLogoutWhenRateLimitUnavailable() throws Exception {

    doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.LOGOUT, CLIENT_IP);

    mockMvc
        .perform(createRequestWithCsrf().cookie(new Cookie(COOKIE_NAME, TOKEN_VALUE)))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(LogoutControllerTest::assertNoDeletionCookie);

    verifyIpRateLimit();

    verifyNoInteractions(logoutService);

    verifyNoOtherAuthenticationProcessing();
  }

  @Test
  @DisplayName("GET Logoutは公開APIとして扱わない")
  void rejectsGetLogoutWithoutAuthentication() throws Exception {

    mockMvc
        .perform(get(LOGOUT_URL))
        .andExpect(status().isUnauthorized())
        .andExpect(LogoutControllerTest::assertNoDeletionCookie);

    verifyNoInteractions(authRateLimitService, logoutService);

    verifyNoOtherAuthenticationProcessing();
  }

  private static MockHttpServletRequestBuilder createRequest() {

    return post(LOGOUT_URL)
        .with(
            request -> {
              request.setRemoteAddr(CLIENT_IP);

              return request;
            });
  }

  private MockHttpServletRequestBuilder createRequestWithCsrf() throws Exception {

    CsrfPair csrfPair = issueCsrfToken();

    return createRequest().cookie(csrfPair.cookie()).header(CSRF_HEADER_NAME, csrfPair.token());
  }

  private CsrfPair issueCsrfToken() throws Exception {

    MvcResult result =
        mockMvc
            .perform(get(CSRF_URL))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.headerName").value(CSRF_HEADER_NAME))
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();

    Cookie csrfCookie = result.getResponse().getCookie(CSRF_COOKIE_NAME);

    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");

    assertThat(csrfCookie).isNotNull();

    assertThat(token).isNotBlank();

    return new CsrfPair(csrfCookie, token);
  }

  private static void assertDeletionCookie(MvcResult result) {

    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .filteredOn(value -> value.startsWith(COOKIE_NAME + "="))
        .singleElement()
        .satisfies(
            value -> {
              assertThat(value.split(";\\s*"))
                  .contains(
                      COOKIE_NAME + "=",
                      "Path=/api/auth",
                      "Max-Age=0",
                      "Secure",
                      "HttpOnly",
                      "SameSite=Lax");

              assertThat(value).contains("; Expires=");

              assertThat(value.split(";\\s*"))
                  .noneMatch(attribute -> attribute.startsWith("Domain="));

              assertThat(value).doesNotContain(TOKEN_VALUE, OTHER_TOKEN_VALUE);
            });
  }

  private static void assertNoDeletionCookie(MvcResult result) throws Exception {

    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .noneMatch(value -> value.startsWith(COOKIE_NAME + "="));

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(TOKEN_VALUE, OTHER_TOKEN_VALUE);

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain("\"accessToken\"", "\"refreshToken\"");
  }

  private void verifyIpRateLimit() {

    verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.LOGOUT, CLIENT_IP);

    verifyNoMoreInteractions(authRateLimitService);
  }

  private void verifyNoOtherAuthenticationProcessing() {

    verifyNoInteractions(
        authService, loginService, refreshService, jwtTokenProvider, authenticatedUserService);
  }

  private record CsrfPair(Cookie cookie, String token) {}
}
