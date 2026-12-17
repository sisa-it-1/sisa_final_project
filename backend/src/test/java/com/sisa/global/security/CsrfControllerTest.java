package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.controller.AuthController;
import com.sisa.domain.auth.dto.request.SignupRequest;
import com.sisa.domain.auth.dto.response.SignupResponse;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.service.*;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.GlobalExceptionHandler;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest(controllers = {CsrfController.class, AuthController.class})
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
@DisplayName("CSRFトークンAPIテスト")
class CsrfControllerTest {

  private static final String CSRF_URL = "/api/auth/csrf";
  private static final String SIGNUP_URL = "/api/auth/signup";

  private static final String CSRF_COOKIE_NAME = "XSRF-TOKEN";
  private static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

  private static final String VALID_REQUEST =
      """
      {
        "email": "user@example.com",
        "password": "TestPassword123!",
        "displayName": "テストユーザー"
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
  @DisplayName("未認証ユーザーがCSRFトークンを取得できる")
  void issuesCsrfTokenWithoutAuthentication() throws Exception {
    mockMvc
        .perform(get(CSRF_URL))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(cookie().exists(CSRF_COOKIE_NAME))
        .andExpect(cookie().httpOnly(CSRF_COOKIE_NAME, true))
        .andExpect(cookie().path(CSRF_COOKIE_NAME, "/"))
        .andExpect(jsonPath("$.headerName").value(CSRF_HEADER_NAME))
        .andExpect(jsonPath("$.parameterName").value("_csrf"))
        .andExpect(jsonPath("$.token").isNotEmpty());

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("発行されたCookieとCSRFトークンで会員登録できる")
  void acceptsIssuedCsrfToken() throws Exception {
    CsrfPair csrfPair = issueCsrfToken();

    when(authService.signup(any(SignupRequest.class)))
        .thenReturn(
            new SignupResponse(
                1L,
                "user@example.com",
                "テストユーザー",
                UserStatus.PENDING,
                VerificationDeliveryStatus.NOT_SENT));

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .cookie(csrfPair.cookie())
                .header(CSRF_HEADER_NAME, csrfPair.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.userId").value(1))
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("NOT_SENT"));

    verify(authService)
        .signup(new SignupRequest("user@example.com", "TestPassword123!", "テストユーザー"));
  }

  @Test
  @DisplayName("CSRFヘッダーが存在しない場合は403を返す")
  void rejectsMissingCsrfHeader() throws Exception {
    CsrfPair csrfPair = issueCsrfToken();

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .cookie(csrfPair.cookie())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("CSRF Cookieが存在しない場合は403を返す")
  void rejectsMissingCsrfCookie() throws Exception {
    CsrfPair csrfPair = issueCsrfToken();

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .header(CSRF_HEADER_NAME, csrfPair.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("不正なCSRFトークンの場合は403を返す")
  void rejectsInvalidCsrfToken() throws Exception {
    CsrfPair csrfPair = issueCsrfToken();

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .cookie(csrfPair.cookie())
                .header(CSRF_HEADER_NAME, "invalid-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(authService);
  }

  @Test
  @DisplayName("異なるCookieとCSRFトークンの組み合わせは拒否される")
  void rejectsMismatchedCsrfToken() throws Exception {
    CsrfPair firstPair = issueCsrfToken();
    CsrfPair secondPair = issueCsrfToken();

    assertThat(firstPair.cookie().getValue()).isNotEqualTo(secondPair.cookie().getValue());

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .cookie(firstPair.cookie())
                .header(CSRF_HEADER_NAME, secondPair.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(authService);
  }

  private CsrfPair issueCsrfToken() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(CSRF_URL))
            .andExpect(status().isOk())
            .andExpect(cookie().exists(CSRF_COOKIE_NAME))
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();

    Cookie csrfCookie = result.getResponse().getCookie(CSRF_COOKIE_NAME);

    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");

    assertThat(csrfCookie).isNotNull();
    assertThat(token).isNotBlank();

    return new CsrfPair(csrfCookie, token);
  }

  private record CsrfPair(Cookie cookie, String token) {}
}
