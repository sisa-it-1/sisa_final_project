package com.sisa.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.*;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.*;
import com.sisa.global.security.TenantContext;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(controllers = AuthController.class)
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
  BearerTokenResolver.class
})
@DisplayName("ログインAPIテスト")
class LoginControllerTest {

  private static final String LOGIN_URL = "/api/auth/login";

  private static final String CLIENT_IP = "192.0.2.50";

  private static final String EMAIL = "user@example.com";

  private static final String PASSWORD = "TestPassword123!";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String ACCESS_TOKEN = "test-access-token";

  private static final String REFRESH_TOKEN = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String VALID_REQUEST =
      """
      {
        "email": "user@example.com",
        "password": "TestPassword123!"
      }
      """;

  @Autowired private MockMvc mockMvc;

  @MockitoBean private AuthService authService;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @MockitoBean private LoginService loginService;

  @MockitoBean private RefreshService refreshService;

  @MockitoBean private LogoutService logoutService;

  @MockitoBean private RefreshTokenCookieResolver refreshTokenCookieResolver;

  @Test
  @DisplayName("正常ログイン時にAccess TokenとRefresh Token Cookieを返す")
  void returnsSuccessfulLoginResponse() throws Exception {

    when(loginService.login(any(LoginRequest.class))).thenReturn(createLoginResult());

    mockMvc
        .perform(loginRequest(VALID_REQUEST).with(csrf().asHeader()))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.accessToken").value(ACCESS_TOKEN))
        .andExpect(jsonPath("$.tokenType").value("Bearer"))
        .andExpect(jsonPath("$.expiresIn").value(899))
        .andExpect(jsonPath("$.scope").value("ACCOUNT"))
        .andExpect(jsonPath("$.tenantId").hasJsonPath())
        .andExpect(jsonPath("$.tenantId").value(org.hamcrest.Matchers.nullValue()))
        .andExpect(jsonPath("$.tenantContext").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.sid").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.sessionId").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.user.userId").value(1))
        .andExpect(jsonPath("$.user.email").value(EMAIL))
        .andExpect(jsonPath("$.user.displayName").value(DISPLAY_NAME))
        .andExpect(jsonPath("$.user.status").value("ACTIVE"))
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.user.passwordHash").doesNotHaveJsonPath())
        .andExpect(content().string(not(containsString(REFRESH_TOKEN))))
        .andExpect(content().string(not(containsString(PASSWORD))))
        .andExpect(
            result -> {
              var cookies =
                  result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                      .filter(value -> value.startsWith("refresh_token="))
                      .toList();

              assertThat(cookies)
                  .singleElement()
                  .satisfies(
                      cookie ->
                          assertThat(cookie)
                              .startsWith("refresh_token=" + REFRESH_TOKEN)
                              .contains(
                                  "Path=/api/auth",
                                  "Max-Age=604799",
                                  "HttpOnly",
                                  "Secure",
                                  "SameSite=Lax")
                              .doesNotContain("Domain="));
            });

    InOrder order = inOrder(authRateLimitService, loginService);

    order.verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.LOGIN, CLIENT_IP);

    order.verify(authRateLimitService).checkEmail(AuthRateLimitEndpoint.LOGIN, EMAIL);

    order.verify(loginService).login(new LoginRequest(EMAIL, PASSWORD));

    verifyNoMoreInteractions(authRateLimitService, loginService);

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("メールアドレスを正規化しパスワード原文を維持する")
  void normalizesEmailWithoutChangingPassword() throws Exception {

    String request =
        """
        {
          "email": "  USER@EXAMPLE.COM  ",
          "password": " TestPassword123! "
        }
        """;

    when(loginService.login(any(LoginRequest.class))).thenReturn(createLoginResult());

    mockMvc.perform(loginRequest(request).with(csrf().asHeader())).andExpect(status().isOk());

    verify(authRateLimitService).checkEmail(AuthRateLimitEndpoint.LOGIN, EMAIL);

    verify(loginService).login(new LoginRequest(EMAIL, " TestPassword123! "));
  }

  @Test
  @DisplayName("不正な入力値ではログイン処理を実行しない")
  void rejectsInvalidRequest() throws Exception {

    mockMvc
        .perform(
            loginRequest(
                    """
                    {
                      "email": "invalid-email",
                      "password": "short"
                    }
                    """)
                .with(csrf().asHeader()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"))
        .andExpect(noRefreshTokenCookie());

    verifyOnlyIpRateLimit();

    verifyNoInteractions(loginService, authService);
  }

  @Test
  @DisplayName("不正なJSONを拒否する")
  void rejectsMalformedJson() throws Exception {

    mockMvc
        .perform(loginRequest("{\"email\":").with(csrf().asHeader()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"))
        .andExpect(noRefreshTokenCookie());

    verifyOnlyIpRateLimit();

    verifyNoInteractions(loginService, authService);
  }

  @Test
  @DisplayName("CSRFトークンがないログインを拒否する")
  void rejectsMissingCsrf() throws Exception {

    mockMvc
        .perform(loginRequest(VALID_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(noRefreshTokenCookie());

    verifyOnlyIpRateLimit();

    verifyNoInteractions(loginService, authService);
  }

  @Test
  @DisplayName("不正なCSRFトークンによるログインを拒否する")
  void rejectsInvalidCsrf() throws Exception {

    mockMvc
        .perform(loginRequest(VALID_REQUEST).with(csrf().asHeader().useInvalidToken()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(noRefreshTokenCookie());

    verifyOnlyIpRateLimit();

    verifyNoInteractions(loginService, authService);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {
        "LOGIN_FAILED",
        "LOGIN_OPERATION_FAILED",
        "REFRESH_TOKEN_UNAVAILABLE",
        "REFRESH_TOKEN_OPERATION_FAILED"
      })
  @DisplayName("認証・Token発行失敗時にTokenを返さない")
  void returnsExpectedLoginError(AuthErrorCode errorCode) throws Exception {

    when(loginService.login(any(LoginRequest.class))).thenThrow(new BusinessException(errorCode));

    mockMvc
        .perform(loginRequest(VALID_REQUEST).with(csrf().asHeader()))
        .andExpect(status().is(errorCode.getStatus().value()))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(errorCode.getStatus().value()))
        .andExpect(jsonPath("$.code").value(errorCode.getCode()))
        .andExpect(jsonPath("$.detail").value(errorCode.getMessage()))
        .andExpect(jsonPath("$.instance").value(LOGIN_URL))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(noSensitiveResponse())
        .andExpect(noRefreshTokenCookie());

    verify(authRateLimitService).checkEmail(AuthRateLimitEndpoint.LOGIN, EMAIL);

    verify(loginService).login(new LoginRequest(EMAIL, PASSWORD));
  }

  @Test
  @DisplayName("Email制限超過時は429とRetry-Afterを返す")
  void rejectsEmailRateLimitExceeded() throws Exception {

    doThrow(new AuthRateLimitExceededException(120))
        .when(authRateLimitService)
        .checkEmail(AuthRateLimitEndpoint.LOGIN, EMAIL);

    mockMvc
        .perform(loginRequest(VALID_REQUEST).with(csrf().asHeader()))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "120"))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(noSensitiveResponse())
        .andExpect(noRefreshTokenCookie());

    verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.LOGIN, CLIENT_IP);

    verify(authRateLimitService).checkEmail(AuthRateLimitEndpoint.LOGIN, EMAIL);

    verifyNoMoreInteractions(authRateLimitService);

    verifyNoInteractions(loginService, authService);
  }

  @Test
  @DisplayName("Email制限のRedis障害時は503を返す")
  void rejectsEmailRateLimitUnavailable() throws Exception {

    doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(authRateLimitService)
        .checkEmail(AuthRateLimitEndpoint.LOGIN, EMAIL);

    mockMvc
        .perform(loginRequest(VALID_REQUEST).with(csrf().asHeader()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(noSensitiveResponse())
        .andExpect(noRefreshTokenCookie());

    verifyNoInteractions(loginService, authService);
  }

  @Test
  @DisplayName("IP制限超過時はEmail制限やログイン処理を実行しない")
  void rejectsIpRateLimitExceeded() throws Exception {

    doThrow(new AuthRateLimitExceededException(45))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.LOGIN, CLIENT_IP);

    mockMvc
        .perform(loginRequest(VALID_REQUEST).with(csrf().asHeader()))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "45"))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(noRefreshTokenCookie());

    verifyOnlyIpRateLimit();

    verifyNoInteractions(loginService, authService);
  }

  @Test
  @DisplayName("GETログインリクエストを公開しない")
  void rejectsGetLogin() throws Exception {

    mockMvc
        .perform(get(LOGIN_URL))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"))
        .andExpect(noRefreshTokenCookie());

    verifyNoInteractions(authRateLimitService, loginService, authService);
  }

  private static MockHttpServletRequestBuilder loginRequest(String requestBody) {

    return post(LOGIN_URL)
        .with(
            request -> {
              request.setRemoteAddr(CLIENT_IP);

              return request;
            })
        .contentType(MediaType.APPLICATION_JSON)
        .content(requestBody);
  }

  private void verifyOnlyIpRateLimit() {

    verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.LOGIN, CLIENT_IP);

    verifyNoMoreInteractions(authRateLimitService);
  }

  private static ResultMatcher noRefreshTokenCookie() {

    return result ->
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
            .noneMatch(cookie -> cookie.startsWith("refresh_token="));
  }

  private static ResultMatcher noSensitiveResponse() {

    return result ->
        assertThat(result.getResponse().getContentAsString())
            .doesNotContain(EMAIL, PASSWORD, ACCESS_TOKEN, REFRESH_TOKEN);
  }

  private static LoginResult createLoginResult() {

    LoginUserResponse user = new LoginUserResponse(1L, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

    LoginResponse response =
        new LoginResponse(ACCESS_TOKEN, "Bearer", 899L, user, TenantContext.account());

    ResponseCookie cookie =
        ResponseCookie.from("refresh_token", REFRESH_TOKEN)
            .httpOnly(true)
            .secure(true)
            .sameSite("Lax")
            .path("/api/auth")
            .maxAge(Duration.ofSeconds(604799))
            .build();

    return new LoginResult(response, cookie);
  }
}
