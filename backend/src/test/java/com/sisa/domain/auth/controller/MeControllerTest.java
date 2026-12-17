package com.sisa.domain.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.service.*;
import com.sisa.domain.auth.token.RefreshTokenCookieResolver;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.*;
import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.UUID;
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
import org.springframework.test.web.servlet.ResultActions;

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
@DisplayName("ログイン会員情報取得APIテスト")
class MeControllerTest {

  private static final String ME_URL = "/api/auth/me";

  private static final String ACCESS_TOKEN = "exampleHeader.examplePayload.exampleSignature";

  private static final Long USER_ID = 1L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final Instant ISSUED_AT = Instant.parse("2026-12-13T10:00:00Z");

  private static final VerifiedAccessToken VERIFIED_TOKEN =
      new VerifiedAccessToken(
          USER_ID,
          "test-token-id",
          ISSUED_AT,
          ISSUED_AT.plusSeconds(900),
          new AccessTokenContext(
              TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

  private static final AuthenticatedUser AUTHENTICATED_USER =
      new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

  @Autowired private MockMvc mockMvc;

  @MockitoBean private AuthService authService;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  @MockitoBean private LoginService loginService;

  @MockitoBean private RefreshService refreshService;

  @MockitoBean private LogoutService logoutService;

  @MockitoBean private RefreshTokenCookieResolver refreshTokenCookieResolver;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @Test
  @DisplayName("正常なAccess Tokenでログイン会員情報のみを返す")
  void returnsAuthenticatedUser() throws Exception {

    mockSuccessfulAuthentication();

    performAuthenticatedRequest()
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.*", hasSize(4)))
        .andExpect(jsonPath("$.userId").value(1))
        .andExpect(jsonPath("$.email").value(EMAIL))
        .andExpect(jsonPath("$.displayName").value(DISPLAY_NAME))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.tokenHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.tokenId").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.name").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.authorities").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.credentials").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.companyId").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.branchId").doesNotHaveJsonPath())
        .andExpect(cookie().doesNotExist("refresh_token"));

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verify(authenticatedUserService).load(USER_ID);

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService);

    verifyNoInteractions(authService, loginService, authRateLimitService);
  }

  @Test
  @DisplayName("他の会員IDを指定しても認証済み会員の情報のみを返す")
  void ignoresClientSuppliedUserId() throws Exception {

    mockSuccessfulAuthentication();

    mockMvc
        .perform(
            get(ME_URL)
                .param("userId", "999")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(1))
        .andExpect(jsonPath("$.email").value(EMAIL));

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verify(authenticatedUserService).load(USER_ID);

    verifyNoMoreInteractions(authenticatedUserService);
  }

  @Test
  @DisplayName("Access Tokenがない場合は401を返す")
  void rejectsMissingAccessToken() throws Exception {

    expectUnauthorized(mockMvc.perform(get(ME_URL)), "SECURITY_UNAUTHORIZED");

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("不正なAuthorization Headerを拒否する")
  void rejectsMalformedAuthorizationHeader() throws Exception {

    expectUnauthorized(
        mockMvc.perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token")),
        "AUTH_ACCESS_TOKEN_INVALID");

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("JWT検証失敗時は会員情報を取得せず401を返す")
  void rejectsInvalidAccessToken() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));

    expectUnauthorized(performAuthenticatedRequest(), "AUTH_ACCESS_TOKEN_INVALID");

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verifyNoInteractions(authenticatedUserService);
  }

  @Test
  @DisplayName("認証対象会員が無効な場合は401を返す")
  void rejectsInvalidAuthenticatedUser() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));

    expectUnauthorized(performAuthenticatedRequest(), "AUTH_ACCESS_TOKEN_INVALID");

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verify(authenticatedUserService).load(USER_ID);
  }

  @Test
  @DisplayName("JWT検証基盤の内部障害時は500を返す")
  void returnsInternalServerErrorForJwtValidationFailure() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_VALIDATION_FAILED));

    expectInternalServerError(performAuthenticatedRequest(), "AUTH_ACCESS_TOKEN_VALIDATION_FAILED");

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verifyNoInteractions(authenticatedUserService);
  }

  @Test
  @DisplayName("会員情報取得の内部障害時は500を返す")
  void returnsInternalServerErrorForUserLookupFailure() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new BusinessException(CommonErrorCode.INTERNAL_SERVER_ERROR));

    expectInternalServerError(performAuthenticatedRequest(), "COMMON_INTERNAL_SERVER_ERROR");

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verify(authenticatedUserService).load(USER_ID);
  }

  @Test
  @DisplayName("認証情報をSessionに保存せず後続リクエストに引き継がない")
  void doesNotPersistAuthenticationBetweenRequests() throws Exception {

    mockSuccessfulAuthentication();

    performAuthenticatedRequest()
        .andExpect(status().isOk())
        .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull())
        .andExpect(cookie().doesNotExist("JSESSIONID"));

    expectUnauthorized(mockMvc.perform(get(ME_URL)), "SECURITY_UNAUTHORIZED");

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verify(authenticatedUserService).load(USER_ID);

    verifyNoMoreInteractions(jwtTokenProvider, authenticatedUserService);
  }

  private void mockSuccessfulAuthentication() {

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID)).thenReturn(AUTHENTICATED_USER);
  }

  private ResultActions performAuthenticatedRequest() throws Exception {

    return mockMvc.perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN));
  }

  private static void expectUnauthorized(ResultActions result, String errorCode) throws Exception {

    result
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.code").value(errorCode))
        .andExpect(jsonPath("$.instance").value(ME_URL))
        .andExpect(jsonPath("$.userId").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.email").doesNotHaveJsonPath())
        .andExpect(
            response ->
                assertThat(response.getResponse().getContentAsString())
                    .doesNotContain(ACCESS_TOKEN));
  }

  private static void expectInternalServerError(ResultActions result, String errorCode)
      throws Exception {

    result
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(jsonPath("$.code").value(errorCode))
        .andExpect(jsonPath("$.instance").value(ME_URL))
        .andExpect(jsonPath("$.userId").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.email").doesNotHaveJsonPath())
        .andExpect(
            response ->
                assertThat(response.getResponse().getContentAsString())
                    .doesNotContain(ACCESS_TOKEN));
  }
}
