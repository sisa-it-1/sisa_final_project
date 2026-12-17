package com.sisa.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthService;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.domain.auth.service.LoginService;
import com.sisa.domain.auth.service.LogoutService;
import com.sisa.domain.auth.service.RefreshResult;
import com.sisa.domain.auth.service.RefreshService;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.*;
import com.sisa.global.security.TenantContext;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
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
@DisplayName("Refresh Token更新API・Securityテスト")
class RefreshControllerTest {

  private static final String REFRESH_URL = "/api/auth/refresh";

  private static final String COOKIE_NAME = "refresh_token";

  private static final String CLIENT_IP = "192.0.2.50";

  private static final String OLD_REFRESH_TOKEN = "A".repeat(43);

  private static final String NEW_REFRESH_TOKEN = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String ACCESS_TOKEN = "new-test-access-token";

  private static final long USER_ID = 42L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String CSRF_URL = "/api/auth/csrf";

  private static final String CSRF_COOKIE_NAME = "XSRF-TOKEN";

  private static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

  private static final String OTHER_REFRESH_TOKEN = "B" + "A".repeat(42);

  private static final ResponseCookie REFRESH_COOKIE =
      ResponseCookie.from(COOKIE_NAME, NEW_REFRESH_TOKEN)
          .httpOnly(true)
          .secure(true)
          .sameSite("Lax")
          .path("/api/auth")
          .maxAge(Duration.ofSeconds(480))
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
  @DisplayName("Access Tokenに依存せずCookieからTokenを更新する")
  void refreshesWithoutAccessToken(String authorization) throws Exception {

    LoginUserResponse user = new LoginUserResponse(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

    RefreshResponse response =
        new RefreshResponse(ACCESS_TOKEN, "Bearer", 900L, user, TenantContext.account());

    when(refreshService.refresh(OLD_REFRESH_TOKEN))
        .thenReturn(new RefreshResult(response, REFRESH_COOKIE));

    MockHttpServletRequestBuilder request =
        createRequestWithCsrf().cookie(new Cookie(COOKIE_NAME, OLD_REFRESH_TOKEN));

    if (authorization != null) {

      request.header(HttpHeaders.AUTHORIZATION, authorization);
    }

    MvcResult result =
        mockMvc
            .perform(request)
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
            .andExpect(jsonPath("$.accessToken").value(ACCESS_TOKEN))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.expiresIn").value(900))
            .andExpect(jsonPath("$.scope").value("ACCOUNT"))
            .andExpect(jsonPath("$.tenantId").hasJsonPath())
            .andExpect(jsonPath("$.tenantId").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.tenantContext").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.sid").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.sessionId").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.user.userId").value(USER_ID))
            .andExpect(jsonPath("$.user.email").value(EMAIL))
            .andExpect(jsonPath("$.user.displayName").value(DISPLAY_NAME))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.refreshTokenCookie").doesNotHaveJsonPath())
            .andReturn();

    assertIssuedRefreshCookie(result);

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(OLD_REFRESH_TOKEN, NEW_REFRESH_TOKEN);

    InOrder order = inOrder(authRateLimitService, refreshService);

    order.verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.REFRESH, CLIENT_IP);

    order.verify(refreshService).refresh(OLD_REFRESH_TOKEN);

    order.verifyNoMoreInteractions();

    verifyNoMoreInteractions(authRateLimitService, refreshService);

    verifyNoInteractions(authService, loginService, jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("Cookieがない場合はBodyやQueryのTokenを使用しない")
  void rejectsMissingCookie() throws Exception {

    mockMvc
        .perform(
            createRequestWithCsrf()
                .param("refreshToken", OLD_REFRESH_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"refreshToken":"%s"}
                    """
                        .formatted(OLD_REFRESH_TOKEN)))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_REFRESH_TOKEN_INVALID"))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verifyNoInteractions(refreshService);
  }

  @Test
  @DisplayName("不正なRefresh Token Cookieを拒否する")
  void rejectsInvalidCookie() throws Exception {

    mockMvc
        .perform(createRequestWithCsrf().cookie(new Cookie(COOKIE_NAME, "invalid-token")))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_REFRESH_TOKEN_INVALID"))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verifyNoInteractions(refreshService);
  }

  @Test
  @DisplayName("同名のRefresh Token Cookieが複数存在する場合は拒否する")
  void rejectsDuplicateCookies() throws Exception {

    mockMvc
        .perform(
            createRequestWithCsrf()
                .cookie(
                    new Cookie(COOKIE_NAME, OLD_REFRESH_TOKEN),
                    new Cookie(COOKIE_NAME, NEW_REFRESH_TOKEN)))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_REFRESH_TOKEN_INVALID"))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verifyNoInteractions(refreshService);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("CSRF Tokenが欠落または不正な場合は更新を拒否する")
  void rejectsMissingOrInvalidCsrf(boolean invalidCsrf) throws Exception {

    MockHttpServletRequestBuilder request =
        createRequest().cookie(new Cookie(COOKIE_NAME, OLD_REFRESH_TOKEN));

    if (invalidCsrf) {

      CsrfPair csrfPair = issueCsrfToken();

      request.cookie(csrfPair.cookie()).header(CSRF_HEADER_NAME, "invalid-csrf-token");
    }

    mockMvc
        .perform(request)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verifyNoInteractions(refreshService, jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @CsvSource({
    "REFRESH_TOKEN_INVALID, 401, AUTH_REFRESH_TOKEN_INVALID",
    "REFRESH_TOKEN_UNAVAILABLE, 503, AUTH_REFRESH_TOKEN_UNAVAILABLE",
    "REFRESH_TOKEN_OPERATION_FAILED, 500, AUTH_REFRESH_TOKEN_OPERATION_FAILED"
  })
  @DisplayName("Refresh Serviceのエラーを維持しCookieを発行しない")
  void preservesRefreshServiceError(AuthErrorCode errorCode, int httpStatus, String responseCode)
      throws Exception {

    when(refreshService.refresh(OLD_REFRESH_TOKEN)).thenThrow(new BusinessException(errorCode));

    mockMvc
        .perform(createRequestWithCsrf().cookie(new Cookie(COOKIE_NAME, OLD_REFRESH_TOKEN)))
        .andExpect(status().is(httpStatus))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value(responseCode))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verify(refreshService).refresh(OLD_REFRESH_TOKEN);

    verifyNoMoreInteractions(refreshService);
  }

  @Test
  @DisplayName("IP制限超過時はCSRF検証より先に429を返す")
  void rejectsRateLimitedRequestBeforeCsrf() throws Exception {

    doThrow(new AuthRateLimitExceededException(45L))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.REFRESH, CLIENT_IP);

    mockMvc
        .perform(createRequest().cookie(new Cookie(COOKIE_NAME, OLD_REFRESH_TOKEN)))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "45"))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verifyNoInteractions(refreshService, jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("IP制限基盤の障害時は503を返して更新しない")
  void rejectsRequestWhenRateLimitUnavailable() throws Exception {

    doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.REFRESH, CLIENT_IP);

    mockMvc
        .perform(createRequestWithCsrf().cookie(new Cookie(COOKIE_NAME, OLD_REFRESH_TOKEN)))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verifyNoInteractions(refreshService, jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("GET Refreshは公開APIとして扱わない")
  void rejectsGetRefreshWithoutAuthentication() throws Exception {

    mockMvc.perform(get(REFRESH_URL)).andExpect(status().isUnauthorized());

    verifyNoInteractions(
        authRateLimitService, refreshService, jwtTokenProvider, authenticatedUserService);
  }

  private static MockHttpServletRequestBuilder createRequest() {

    return post(REFRESH_URL)
        .with(
            request -> {
              request.setRemoteAddr(CLIENT_IP);

              return request;
            });
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("実際に発行されたCSRF CookieとHeaderでTokenを更新する")
  void refreshesWithIssuedCsrfToken(boolean conflictingToken) throws Exception {

    CsrfPair csrfPair = issueCsrfToken();

    LoginUserResponse user = new LoginUserResponse(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

    RefreshResponse response =
        new RefreshResponse(ACCESS_TOKEN, "Bearer", 900L, user, TenantContext.account());

    when(refreshService.refresh(OLD_REFRESH_TOKEN))
        .thenReturn(new RefreshResult(response, REFRESH_COOKIE));

    MockHttpServletRequestBuilder request =
        createRequest()
            .cookie(csrfPair.cookie(), new Cookie(COOKIE_NAME, OLD_REFRESH_TOKEN))
            .header(CSRF_HEADER_NAME, csrfPair.token());

    if (conflictingToken) {

      request
          .header(HttpHeaders.AUTHORIZATION, "Bearer " + OTHER_REFRESH_TOKEN)
          .header("X-Refresh-Token", OTHER_REFRESH_TOKEN)
          .param("refreshToken", OTHER_REFRESH_TOKEN)
          .contentType(MediaType.APPLICATION_JSON)
          .content(
              """
              {"refreshToken":"%s"}
              """
                  .formatted(OTHER_REFRESH_TOKEN));
    }

    MvcResult result =
        mockMvc
            .perform(request)
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
            .andExpect(jsonPath("$.accessToken").value(ACCESS_TOKEN))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.expiresIn").value(900))
            .andExpect(jsonPath("$.scope").value("ACCOUNT"))
            .andExpect(jsonPath("$.tenantId").hasJsonPath())
            .andExpect(jsonPath("$.tenantId").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.tenantContext").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.sid").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.sessionId").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.user.userId").value(USER_ID))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
            .andReturn();

    assertIssuedRefreshCookie(result);

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(OLD_REFRESH_TOKEN, NEW_REFRESH_TOKEN, OTHER_REFRESH_TOKEN);

    InOrder order = inOrder(authRateLimitService, refreshService);

    order.verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.REFRESH, CLIENT_IP);

    order.verify(refreshService).refresh(OLD_REFRESH_TOKEN);

    verifyNoMoreInteractions(authRateLimitService, refreshService);

    verifyNoInteractions(authService, loginService, jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"MISSING_COOKIE", "MISSING_HEADER", "INVALID_HEADER", "MISMATCHED_HEADER"})
  @DisplayName("CSRF CookieまたはHeaderが欠落・不正な場合は更新を拒否する")
  void rejectsInvalidIssuedCsrfToken(String scenario) throws Exception {

    CsrfPair csrfPair = issueCsrfToken();

    MockHttpServletRequestBuilder request =
        createRequest().cookie(new Cookie(COOKIE_NAME, OLD_REFRESH_TOKEN));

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

      default -> throw new IllegalArgumentException("Unsupported CSRF test scenario.");
    }

    mockMvc
        .perform(request)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verifyNoInteractions(
        refreshService, authService, loginService, jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("Refresh TokenをHeaderのみで送信しても更新を許可しない")
  void rejectsRefreshTokenProvidedOnlyInHeaders() throws Exception {

    CsrfPair csrfPair = issueCsrfToken();

    mockMvc
        .perform(
            createRequest()
                .cookie(csrfPair.cookie())
                .header(CSRF_HEADER_NAME, csrfPair.token())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + OLD_REFRESH_TOKEN)
                .header("X-Refresh-Token", OLD_REFRESH_TOKEN))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_REFRESH_TOKEN_INVALID"))
        .andExpect(RefreshControllerTest::assertNoIssuedTokens);

    verifyIpRateLimit();

    verifyNoInteractions(
        refreshService, authService, loginService, jwtTokenProvider, authenticatedUserService);
  }

  private static void assertIssuedRefreshCookie(MvcResult result) {

    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .filteredOn(value -> value.startsWith(COOKIE_NAME + "="))
        .singleElement()
        .satisfies(
            value -> {
              assertThat(value.split(";\\s*"))
                  .contains(
                      COOKIE_NAME + "=" + NEW_REFRESH_TOKEN,
                      "Path=/api/auth",
                      "Max-Age=480",
                      "Secure",
                      "HttpOnly",
                      "SameSite=Lax");

              assertThat(value).contains("; Expires=");

              assertThat(value.split(";\\s*"))
                  .noneMatch(attribute -> attribute.startsWith("Domain="));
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

  private record CsrfPair(Cookie cookie, String token) {}

  private void verifyIpRateLimit() {

    verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.REFRESH, CLIENT_IP);

    verifyNoMoreInteractions(authRateLimitService);
  }

  private static void assertNoIssuedTokens(MvcResult result) throws Exception {

    jsonPath("$.accessToken").doesNotHaveJsonPath().match(result);

    jsonPath("$.refreshToken").doesNotHaveJsonPath().match(result);

    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .noneMatch(value -> value.startsWith(COOKIE_NAME + "="));

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(OLD_REFRESH_TOKEN, NEW_REFRESH_TOKEN, ACCESS_TOKEN);
  }
}
