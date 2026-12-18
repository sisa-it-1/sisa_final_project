package com.sisa.global.security;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.controller.AuthController;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.service.*;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {AuthController.class, CsrfController.class})
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.auth.rate-limit.trusted-proxies[0]=172.30.54.10"})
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
@DisplayName("認証APIのIP単位Rate Limiting Filterテスト")
class AuthRateLimitFilterTest {

  private static final String SIGNUP_URL = "/api/auth/signup";

  private static final String CSRF_URL = "/api/auth/csrf";

  private static final String CLIENT_IP = "192.0.2.50";

  private static final String TRUSTED_PROXY = "172.30.54.10";

  private static final String LOGIN_URL = "/api/auth/login";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private AuthService authService;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @MockitoBean private LoginService loginService;

  @MockitoBean private RefreshService refreshService;

  @MockitoBean private LogoutService logoutService;

  @MockitoBean private RefreshTokenCookieResolver refreshTokenCookieResolver;

  @ParameterizedTest
  @CsvSource({
    "/api/auth/signup, SIGNUP",
    "/api/auth/verify-email, VERIFY_EMAIL",
    "/api/auth/resend-verification-code, RESEND_VERIFICATION_CODE",
    "/api/auth/login, LOGIN"
  })
  @DisplayName("対象の認証APIにIP制限を一度だけ適用する")
  void checksRateLimitOnce(String path, AuthRateLimitEndpoint endpoint) throws Exception {

    mockMvc
        .perform(
            post(path)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);

                      return request;
                    })
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{"))
        .andExpect(status().isBadRequest());

    verify(authRateLimitService, times(1)).checkIp(endpoint, CLIENT_IP);

    verifyNoInteractions(authService, loginService);
  }

  @Test
  @DisplayName("IP制限超過時に429とRetry-Afterを返す")
  void returnsTooManyRequestsWhenLimitExceeded() throws Exception {

    doThrow(new AuthRateLimitExceededException(46))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.SIGNUP, CLIENT_IP);

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    })
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "46"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(429))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(jsonPath("$.instance").value(SIGNUP_URL));

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("Redis障害時に503を返す")
  void returnsServiceUnavailableWhenRedisFails() throws Exception {

    doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.SIGNUP, CLIENT_IP);

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    })
                .with(csrf()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"));

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("想定外のRate Limiting障害時に500を返す")
  void returnsInternalServerErrorForUnexpectedFailure() throws Exception {

    doThrow(new IllegalStateException("internal-error"))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.SIGNUP, CLIENT_IP);

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    })
                .with(csrf()))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"));

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("CSRFトークンがない場合もIP制限を実行する")
  void checksRateLimitBeforeCsrf() throws Exception {

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    }))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.SIGNUP, CLIENT_IP);

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("IP制限超過時はCSRF検証より先に429を返す")
  void rejectsExceededLimitBeforeCsrf() throws Exception {

    doThrow(new AuthRateLimitExceededException(30))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.SIGNUP, CLIENT_IP);

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    }))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"));

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("信頼できない接続元の偽装IPを無視する")
  void ignoresSpoofedIp() throws Exception {

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    })
                .header("X-Real-IP", "198.51.100.10")
                .header("X-Forwarded-For", "198.51.100.20"))
        .andExpect(status().isForbidden());

    verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.SIGNUP, CLIENT_IP);
  }

  @Test
  @DisplayName("信頼できるProxyからのクライアントIPを使用する")
  void usesClientIpFromTrustedProxy() throws Exception {

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(TRUSTED_PROXY);
                      return request;
                    })
                .header("X-Real-IP", CLIENT_IP))
        .andExpect(status().isForbidden());

    verify(authRateLimitService).checkIp(AuthRateLimitEndpoint.SIGNUP, CLIENT_IP);
  }

  @Test
  @DisplayName("CSRFトークン取得APIにはIP制限を適用しない")
  void skipsCsrfEndpoint() throws Exception {

    mockMvc.perform(get(CSRF_URL)).andExpect(status().isOk());

    verifyNoInteractions(authRateLimitService);
  }

  @Test
  @DisplayName("対象外のHTTPメソッドにはIP制限を適用しない")
  void skipsOtherHttpMethods() throws Exception {

    mockMvc.perform(get(SIGNUP_URL));

    verifyNoInteractions(authRateLimitService);
  }

  @Test
  @DisplayName("対象外のAPIにはIP制限を適用しない")
  void skipsUnrelatedEndpoints() throws Exception {

    mockMvc.perform(post("/api/other").with(csrf())).andExpect(status().isUnauthorized());

    verifyNoInteractions(authRateLimitService);
  }

  @Test
  @DisplayName("ログインAPIにIP制限を一度だけ適用する")
  void checksLoginIpRateLimitOnce() throws Exception {

    mockMvc
        .perform(
            post(LOGIN_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);

                      return request;
                    }))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verify(authRateLimitService, times(1)).checkIp(AuthRateLimitEndpoint.LOGIN, CLIENT_IP);

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("ログインIP制限超過時はCSRF検証より先に429を返す")
  void rejectsLoginBeforeCsrfWhenRateLimited() throws Exception {

    doThrow(new AuthRateLimitExceededException(45L))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.LOGIN, CLIENT_IP);

    mockMvc
        .perform(
            post(LOGIN_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);

                      return request;
                    }))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "45"))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(jsonPath("$.instance").value(LOGIN_URL));

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("ログインIP制限のRedis障害時は503を返す")
  void rejectsLoginWhenRedisIsUnavailable() throws Exception {

    doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.LOGIN, CLIENT_IP);

    mockMvc
        .perform(
            post(LOGIN_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);

                      return request;
                    }))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));

    verifyNoInteractions(authService);
  }

  @ParameterizedTest
  @CsvSource({
    "/api/auth/google/challenge, GOOGLE_CHALLENGE",
    "/api/auth/google/login, GOOGLE_LOGIN"
  })
  @DisplayName("Google認証APIのIP制限をCSRF検証前に一度だけ適用する")
  void checksGoogleRateLimitBeforeCsrf(String path, AuthRateLimitEndpoint endpoint)
      throws Exception {
    mockMvc
        .perform(
            post(path)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    }))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));
    verify(authRateLimitService, times(1)).checkIp(endpoint, CLIENT_IP);
    verifyNoInteractions(authService, loginService, jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @CsvSource({
    "/api/auth/google/challenge, GOOGLE_CHALLENGE",
    "/api/auth/google/login, GOOGLE_LOGIN"
  })
  @DisplayName("Google認証のIP制限超過時は429とRetry-Afterを返す")
  void rejectsGoogleRateLimitBeforeCsrf(String path, AuthRateLimitEndpoint endpoint)
      throws Exception {
    doThrow(new AuthRateLimitExceededException(45L))
        .when(authRateLimitService)
        .checkIp(endpoint, CLIENT_IP);
    mockMvc
        .perform(
            post(path)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    }))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "45"))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
        .andExpect(jsonPath("$.instance").value(path));
    verify(authRateLimitService, times(1)).checkIp(endpoint, CLIENT_IP);
    verifyNoInteractions(authService, loginService, jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @CsvSource({
    "/api/auth/google/challenge, GOOGLE_CHALLENGE",
    "/api/auth/google/login, GOOGLE_LOGIN"
  })
  @DisplayName("Google認証のRate Limiting障害時に503を返す")
  void rejectsGoogleWhenRateLimitRedisFails(String path, AuthRateLimitEndpoint endpoint)
      throws Exception {
    doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(authRateLimitService)
        .checkIp(endpoint, CLIENT_IP);
    mockMvc
        .perform(
            post(path)
                .with(
                    request -> {
                      request.setRemoteAddr(CLIENT_IP);
                      return request;
                    })
                .with(csrf()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
    verify(authRateLimitService, times(1)).checkIp(endpoint, CLIENT_IP);
    verifyNoInteractions(authService, loginService, jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @CsvSource({"/api/auth/google/challenge", "/api/auth/google/login"})
  @DisplayName("GETによるGoogle認証APIへのアクセスにはIP制限を適用しない")
  void skipsGetGoogleRequests(String path) throws Exception {
    mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    verifyNoInteractions(authRateLimitService, jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("GETログインリクエストにはIP制限を適用しない")
  void skipsGetLoginRequest() throws Exception {

    mockMvc.perform(get(LOGIN_URL)).andExpect(status().isUnauthorized());

    verifyNoInteractions(authRateLimitService);

    verifyNoInteractions(authService);
  }

  private static final String TENANT_CONTEXT_URL = "/api/auth/tenant-context";

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("会社コンテキストの両メソッドに同じIP制限を一度だけ適用する")
  void checksTenantContextBeforeCsrf(String method) throws Exception {
    mockMvc
        .perform(
            request(HttpMethod.valueOf(method), TENANT_CONTEXT_URL)
                .with(
                    r -> {
                      r.setRemoteAddr(CLIENT_IP);
                      return r;
                    })
                .header("X-Real-IP", "198.51.100.10"))
        .andExpect(status().isForbidden());
    verify(authRateLimitService, times(1)).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, CLIENT_IP);
    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("会社コンテキスト制限超過時はCSRFより先に429を返す")
  void rejectsTenantContextLimit(String method) throws Exception {
    doThrow(new AuthRateLimitExceededException(45L))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, CLIENT_IP);
    mockMvc
        .perform(
            request(HttpMethod.valueOf(method), TENANT_CONTEXT_URL)
                .with(
                    r -> {
                      r.setRemoteAddr(CLIENT_IP);
                      return r;
                    }))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "45"))
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"));
    verify(authRateLimitService, times(1)).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, CLIENT_IP);
    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("会社コンテキスト制限の基盤障害時は503を返す")
  void rejectsTenantContextUnavailable(String method) throws Exception {
    doThrow(new BusinessException(AuthErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, CLIENT_IP);
    mockMvc
        .perform(
            request(HttpMethod.valueOf(method), TENANT_CONTEXT_URL)
                .with(
                    r -> {
                      r.setRemoteAddr(CLIENT_IP);
                      return r;
                    }))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"));
    verify(authRateLimitService, times(1)).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, CLIENT_IP);
    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("会社コンテキスト制限の内部障害時は500を返す")
  void rejectsTenantContextUnexpectedFailure(String method) throws Exception {
    doThrow(new IllegalStateException("internal-error"))
        .when(authRateLimitService)
        .checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, CLIENT_IP);
    mockMvc
        .perform(
            request(HttpMethod.valueOf(method), TENANT_CONTEXT_URL)
                .with(
                    r -> {
                      r.setRemoteAddr(CLIENT_IP);
                      return r;
                    }))
        .andExpect(status().isInternalServerError())
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"));
    verify(authRateLimitService, times(1)).checkIp(AuthRateLimitEndpoint.TENANT_CONTEXT, CLIENT_IP);
    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"GET", "PUT", "PATCH"})
  @DisplayName("会社コンテキストの対象外メソッドにはIP制限を適用しない")
  void skipsOtherTenantContextMethods(String method) throws Exception {
    mockMvc
        .perform(request(HttpMethod.valueOf(method), TENANT_CONTEXT_URL).with(csrf()))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(authRateLimitService);
  }
}
