package com.sisa.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.config.GoogleAuthProperties;
import com.sisa.domain.auth.config.GoogleChallengeProperties;
import com.sisa.domain.auth.config.LoginCookieProperties;
import com.sisa.domain.auth.dto.request.GoogleLoginRequest;
import com.sisa.domain.auth.dto.response.LoginResponse;
import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleChallenge;
import com.sisa.domain.auth.google.GoogleChallengeCookie;
import com.sisa.domain.auth.service.GoogleChallengeService;
import com.sisa.domain.auth.service.GoogleLoginService;
import com.sisa.domain.auth.service.LoginResult;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.TenantContext;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

@DisplayName("Google認証Controller API契約テスト")
class GoogleLoginControllerTest {

  private static final String CHALLENGE_URL = "/api/auth/google/challenge";

  private static final String LOGIN_URL = "/api/auth/google/login";

  private static final String CHALLENGE_COOKIE = "google_auth_challenge";

  private static final String CHALLENGE_ID = "A".repeat(43);

  private static final String NONCE = "B".repeat(42) + "A";

  private static final String CREDENTIAL = "mock.google.id-token";

  private static final String ACCESS_TOKEN = "test-access-token";

  private static final String REFRESH_TOKEN = "test-refresh-token";

  private static final String VALID_REQUEST =
      """
      {
        "credential": "mock.google.id-token"
      }
      """;

  private GoogleChallengeService googleChallengeService;

  private GoogleLoginService googleLoginService;

  private GoogleChallengeCookie googleChallengeCookie;

  private LocalValidatorFactoryBean validator;

  private MockMvc mockMvc;

  @BeforeEach
  void setUp() {

    googleChallengeService = mock(GoogleChallengeService.class);

    googleLoginService = mock(GoogleLoginService.class);

    googleChallengeCookie =
        new GoogleChallengeCookie(
            new LoginCookieProperties(true), new GoogleChallengeProperties(Duration.ofMinutes(5)));

    validator = new LocalValidatorFactoryBean();

    validator.afterPropertiesSet();

    mockMvc = createMockMvc(true);
  }

  @AfterEach
  void tearDown() {

    validator.close();
  }

  @Test
  @DisplayName("Challenge発行時にNonceとHttpOnly Cookieを返す")
  void returnsChallenge() throws Exception {

    GoogleChallenge challenge =
        new GoogleChallenge(NONCE, 300L, googleChallengeCookie.create(CHALLENGE_ID));

    when(googleChallengeService.issue()).thenReturn(challenge);

    mockMvc
        .perform(post(CHALLENGE_URL))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.nonce").value(NONCE))
        .andExpect(jsonPath("$.expiresIn").value(300))
        .andExpect(jsonPath("$.challengeId").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.cookie").doesNotHaveJsonPath())
        .andExpect(
            result -> {
              assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                  .singleElement()
                  .satisfies(
                      cookie ->
                          assertThat(cookie)
                              .startsWith(CHALLENGE_COOKIE + "=" + CHALLENGE_ID)
                              .contains(
                                  "Path=/api/auth/google",
                                  "Max-Age=300",
                                  "HttpOnly",
                                  "Secure",
                                  "SameSite=Lax")
                              .doesNotContain("Domain="));

              assertThat(result.getResponse().getContentAsString()).doesNotContain(CHALLENGE_ID);
            });

    verify(googleChallengeService).issue();

    verifyNoInteractions(googleLoginService);
  }

  @Test
  @DisplayName("Googleログイン成功時に共通TokenとChallenge削除Cookieを返す")
  void returnsSuccessfulLogin() throws Exception {

    when(googleLoginService.login(new GoogleLoginRequest(CREDENTIAL), CHALLENGE_ID))
        .thenReturn(createLoginResult());

    mockMvc
        .perform(loginRequest(VALID_REQUEST).cookie(new Cookie(CHALLENGE_COOKIE, CHALLENGE_ID)))
        .andExpect(status().isOk())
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
        .andExpect(jsonPath("$.user.userId").value(100))
        .andExpect(jsonPath("$.user.email").value("google-user@gmail.com"))
        .andExpect(jsonPath("$.user.status").value("ACTIVE"))
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(
            result -> {
              var cookies = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);

              assertThat(cookies).hasSize(2);

              assertThat(cookies)
                  .anySatisfy(
                      cookie ->
                          assertThat(cookie)
                              .startsWith("refresh_token=" + REFRESH_TOKEN)
                              .contains("Path=/api/auth", "HttpOnly", "Secure", "SameSite=Lax"));

              assertThat(cookies)
                  .anySatisfy(
                      cookie ->
                          assertThat(cookie)
                              .startsWith(CHALLENGE_COOKIE + "=;")
                              .contains(
                                  "Path=/api/auth/google",
                                  "Max-Age=0",
                                  "HttpOnly",
                                  "Secure",
                                  "SameSite=Lax"));

              assertThat(result.getResponse().getContentAsString())
                  .doesNotContain(CREDENTIAL, CHALLENGE_ID, REFRESH_TOKEN);
            });

    verify(googleLoginService).login(new GoogleLoginRequest(CREDENTIAL), CHALLENGE_ID);

    verifyNoInteractions(googleChallengeService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"MISSING", "INVALID", "DUPLICATE"})
  @DisplayName("欠落・不正・重複Challenge Cookieを拒否する")
  void rejectsInvalidChallengeCookie(String scenario) throws Exception {

    MockHttpServletRequestBuilder request = loginRequest(VALID_REQUEST);

    switch (scenario) {
      case "INVALID" -> request.cookie(new Cookie(CHALLENGE_COOKIE, "invalid"));

      case "DUPLICATE" ->
          request.cookie(
              new Cookie(CHALLENGE_COOKIE, CHALLENGE_ID), new Cookie(CHALLENGE_COOKIE, NONCE));

      default -> {}
    }

    mockMvc
        .perform(request)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_GOOGLE_CHALLENGE_INVALID"))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

    verifyNoInteractions(googleLoginService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"credential\":\"\"}", "{\"credential\":\"   \"}"})
  @DisplayName("不正なCredential入力を拒否する")
  void rejectsInvalidRequest(String body) throws Exception {

    mockMvc
        .perform(loginRequest(body).cookie(new Cookie(CHALLENGE_COOKIE, CHALLENGE_ID)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"))
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

    verifyNoInteractions(googleLoginService);
  }

  @Test
  @DisplayName("不正なJSONを拒否する")
  void rejectsMalformedJson() throws Exception {

    mockMvc
        .perform(
            loginRequest("{\"credential\":").cookie(new Cookie(CHALLENGE_COOKIE, CHALLENGE_ID)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"))
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

    verifyNoInteractions(googleLoginService);
  }

  @Test
  @DisplayName("Google認証無効時はCookieがなくても503を返す")
  void rejectsDisabledGoogleLogin() throws Exception {

    MockMvc disabledMockMvc = createMockMvc(false);

    disabledMockMvc
        .perform(loginRequest(VALID_REQUEST))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_GOOGLE_AUTH_DISABLED"))
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

    verifyNoInteractions(googleChallengeService, googleLoginService);
  }

  @Test
  @DisplayName("Challenge発行障害時はNonceとCookieを返さない")
  void rejectsChallengeIssueFailure() throws Exception {

    when(googleChallengeService.issue())
        .thenThrow(new BusinessException(AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE));

    mockMvc
        .perform(post(CHALLENGE_URL))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_GOOGLE_AUTH_UNAVAILABLE"))
        .andExpect(jsonPath("$.nonce").doesNotHaveJsonPath())
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

    verifyNoInteractions(googleLoginService);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthErrorCode.class,
      names = {
        "GOOGLE_ID_TOKEN_INVALID",
        "GOOGLE_CHALLENGE_INVALID",
        "GOOGLE_LOGIN_FAILED",
        "GOOGLE_ACCOUNT_CONFLICT",
        "GOOGLE_AUTH_UNAVAILABLE",
        "GOOGLE_AUTH_OPERATION_FAILED",
        "REFRESH_TOKEN_UNAVAILABLE",
        "REFRESH_TOKEN_OPERATION_FAILED"
      })
  @DisplayName("ログイン失敗時はTokenを返さず業務エラーを維持する")
  void returnsLoginFailure(AuthErrorCode errorCode) throws Exception {

    when(googleLoginService.login(new GoogleLoginRequest(CREDENTIAL), CHALLENGE_ID))
        .thenThrow(new BusinessException(errorCode));

    mockMvc
        .perform(loginRequest(VALID_REQUEST).cookie(new Cookie(CHALLENGE_COOKIE, CHALLENGE_ID)))
        .andExpect(status().is(errorCode.getStatus().value()))
        .andExpect(jsonPath("$.code").value(errorCode.getCode()))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        .andExpect(
            result ->
                assertThat(result.getResponse().getContentAsString())
                    .doesNotContain(CREDENTIAL, CHALLENGE_ID));

    verify(googleLoginService).login(new GoogleLoginRequest(CREDENTIAL), CHALLENGE_ID);
  }

  private MockMvc createMockMvc(boolean enabled) {

    GoogleAuthProperties properties =
        new GoogleAuthProperties(
            enabled,
            "test.apps.googleusercontent.com",
            Duration.ofSeconds(3),
            Duration.ofSeconds(3));

    GoogleLoginController controller =
        new GoogleLoginController(
            properties, googleChallengeService, googleChallengeCookie, googleLoginService);

    return MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new GlobalExceptionHandler())
        .setValidator(validator)
        .build();
  }

  private static MockHttpServletRequestBuilder loginRequest(String body) {

    return post(LOGIN_URL).contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private static LoginResult createLoginResult() {

    LoginUserResponse user =
        new LoginUserResponse(100L, "google-user@gmail.com", "Googleユーザー", UserStatus.ACTIVE);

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
