package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.error.GlobalExceptionHandler;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(controllers = SecurityConfigTest.TestController.class)
@ActiveProfiles("test")
@Import({
  SecurityConfig.class,
  SecurityErrorResponseWriter.class,
  CustomAuthenticationEntryPoint.class,
  CustomAccessDeniedHandler.class,
  GlobalExceptionHandler.class,
  SecurityConfigTest.TestController.class,
  AuthRateLimitConfig.class,
  AuthRateLimitFilter.class,
  ClientIpResolver.class,
  BearerTokenResolver.class
})
@DisplayName("認証・認可基盤テスト")
class SecurityConfigTest {
  private static final String PROTECTED_URL = "/test/security/protected";

  private static final String PRINCIPAL_URL = "/test/security/principal";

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

  @Autowired private SecurityFilterChain securityFilterChain;

  @Autowired private JwtAuthenticationFilter jwtAuthenticationFilter;

  @Autowired
  @Qualifier("jwtAuthenticationFilterRegistration") private FilterRegistrationBean<JwtAuthenticationFilter> jwtAuthenticationFilterRegistration;

  @Autowired private MockMvc mockMvc;

  @Autowired private PasswordEncoder passwordEncoder;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @Test
  @DisplayName("ヘルスチェックのパスには認証なしでアクセスできる")
  void allowsHealthCheckWithoutAuthentication() throws Exception {
    mockMvc
        .perform(get("/actuator/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }

  @Test
  @DisplayName("未認証ユーザーの保護対象APIへのアクセスは401を返す")
  void rejectsUnauthenticatedRequest() throws Exception {
    mockMvc
        .perform(get("/test/security/protected"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        .andExpect(jsonPath("$.type").value("about:blank"))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.title").value("Unauthorized"))
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"))
        .andExpect(jsonPath("$.detail").value("Authentication is required."))
        .andExpect(jsonPath("$.instance").value("/test/security/protected"));
  }

  @Test
  @WithMockUser
  @DisplayName("認証済みユーザーは保護対象APIにアクセスできる")
  void allowsAuthenticatedRequest() throws Exception {
    mockMvc
        .perform(get("/test/security/protected"))
        .andExpect(status().isOk())
        .andExpect(content().string("OK"));
  }

  @Test
  @WithMockUser
  @DisplayName("CSRFトークンが存在しないPOSTリクエストは403を返す")
  void rejectsMissingCsrfToken() throws Exception {
    mockMvc
        .perform(post("/test/security/protected"))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(403))
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(jsonPath("$.detail").value("Access is denied."));
  }

  @Test
  @WithMockUser
  @DisplayName("不正なCSRFトークンを含むリクエストは403を返す")
  void rejectsInvalidCsrfToken() throws Exception {
    mockMvc
        .perform(post("/test/security/protected").with(csrf().useInvalidToken()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));
  }

  @Test
  @WithMockUser
  @DisplayName("認証済みユーザーは有効なCSRFトークンでPOSTできる")
  void allowsAuthenticatedRequestWithCsrfToken() throws Exception {
    mockMvc
        .perform(post("/test/security/protected").with(csrf().asHeader()))
        .andExpect(status().isOk())
        .andExpect(content().string("OK"));
  }

  @Test
  @DisplayName("有効なCSRFトークンがあっても未認証の場合は401を返す")
  void rejectsUnauthenticatedRequestWithCsrfToken() throws Exception {
    mockMvc
        .perform(post("/test/security/protected").with(csrf().asHeader()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  @WithMockUser
  @DisplayName("MVC内で発生した認証例外は401を返す")
  void handlesMvcAuthenticationException() throws Exception {
    mockMvc
        .perform(get("/test/security/authentication-error"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"))
        .andExpect(content().string(not(containsString("internal-authentication-error"))));
  }

  @Test
  @WithMockUser
  @DisplayName("MVC内で発生したアクセス拒否例外は403を返す")
  void handlesMvcAccessDeniedException() throws Exception {
    mockMvc
        .perform(get("/test/security/access-denied"))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(403))
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(content().string(not(containsString("internal-access-denied-error"))));
  }

  @Test
  @DisplayName("パスワードを安全にハッシュ化して照合できる")
  void encodesAndMatchesPassword() {
    String rawPassword = "TestPassword123!";

    String encodedPassword = passwordEncoder.encode(rawPassword);

    assertThat(encodedPassword).isNotEqualTo(rawPassword).startsWith("{bcrypt}");

    assertThat(passwordEncoder.matches(rawPassword, encodedPassword)).isTrue();
  }

  @Test
  @DisplayName("誤ったパスワードでは照合に失敗する")
  void rejectsIncorrectPassword() {
    String encodedPassword = passwordEncoder.encode("TestPassword123!");

    assertThat(passwordEncoder.matches("WrongPassword", encodedPassword)).isFalse();
  }

  @Test
  @DisplayName("同じパスワードでも異なるハッシュ値が生成される")
  void generatesDifferentHashesForSamePassword() {
    String rawPassword = "TestPassword123!";

    String firstHash = passwordEncoder.encode(rawPassword);
    String secondHash = passwordEncoder.encode(rawPassword);

    assertThat(firstHash).isNotEqualTo(secondHash);

    assertThat(passwordEncoder.matches(rawPassword, firstHash)).isTrue();

    assertThat(passwordEncoder.matches(rawPassword, secondHash)).isTrue();
  }

  @Test
  @DisplayName("GETメソッドによるメール認証APIへの未認証アクセスは許可しない")
  void rejectsGetEmailVerificationWithoutAuthentication() throws Exception {

    mockMvc
        .perform(get("/api/auth/verify-email"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  @DisplayName("未認証ユーザーは有効なCSRFトークンで更新APIにアクセスできる")
  void permitsRefreshWithoutAccessToken() throws Exception {

    mockMvc.perform(post("/api/auth/refresh").with(csrf().asHeader())).andExpect(status().isOk());

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("GETメソッドによる会員登録APIへの未認証アクセスは許可しない")
  void rejectsGetSignupWithoutAuthentication() throws Exception {
    mockMvc
        .perform(get("/api/auth/signup"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  @DisplayName("POSTメソッドによるCSRF取得APIへの未認証アクセスは許可しない")
  void rejectsPostCsrfWithoutAuthentication() throws Exception {
    mockMvc
        .perform(post("/api/auth/csrf").with(csrf().asHeader()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  @DisplayName("公開対象外の認証APIには認証が必要である")
  void rejectsOtherAuthEndpoints() throws Exception {
    mockMvc
        .perform(get("/api/auth/private"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  @DisplayName("有効なCSRFトークンがあっても公開対象外のAPIには認証が必要である")
  void rejectsProtectedAuthPostWithValidCsrf() throws Exception {
    mockMvc
        .perform(post("/api/auth/link/google").with(csrf().asHeader()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  @DisplayName("未認証ユーザーは有効なCSRFトークンで再発行APIにアクセスできる")
  void allowsUnauthenticatedResendWithCsrf() throws Exception {

    mockMvc
        .perform(post("/api/auth/resend-verification-code").with(csrf().asHeader()))
        .andExpect(status().isOk())
        .andExpect(content().string("OK"));
  }

  @Test
  @DisplayName("GETメソッドによる再発行APIへの未認証アクセスを拒否する")
  void rejectsGetResendWithoutAuthentication() throws Exception {

    mockMvc
        .perform(get("/api/auth/resend-verification-code"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  @DisplayName("CSRFトークンがない再発行APIへのアクセスを拒否する")
  void rejectsResendWithoutCsrfToken() throws Exception {

    mockMvc
        .perform(post("/api/auth/resend-verification-code"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));
  }

  @Test
  @DisplayName("不正なCSRFトークンによる再発行APIへのアクセスを拒否する")
  void rejectsResendWithInvalidCsrfToken() throws Exception {

    mockMvc
        .perform(
            post("/api/auth/resend-verification-code").with(csrf().asHeader().useInvalidToken()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));
  }

  @Test
  @DisplayName("未認証ユーザーは有効なCSRFトークンでログインAPIにアクセスできる")
  void allowsUnauthenticatedLoginWithCsrf() throws Exception {

    mockMvc
        .perform(post("/api/auth/login").with(csrf().asHeader()))
        .andExpect(status().isOk())
        .andExpect(content().string("OK"));
  }

  @Test
  @DisplayName("CSRFトークンがないログインリクエストを拒否する")
  void rejectsLoginWithoutCsrf() throws Exception {

    mockMvc
        .perform(post("/api/auth/login"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));
  }

  @Test
  @DisplayName("不正なCSRFトークンによるログインを拒否する")
  void rejectsLoginWithInvalidCsrf() throws Exception {

    mockMvc
        .perform(post("/api/auth/login").with(csrf().asHeader().useInvalidToken()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));
  }

  @Test
  @DisplayName("GETメソッドによるログインAPIへの未認証アクセスを拒否する")
  void rejectsGetLoginWithoutAuthentication() throws Exception {

    mockMvc
        .perform(get("/api/auth/login"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  @DisplayName("JWT認証FilterをSecurityFilterChainに一度だけ登録する")
  void registersJwtFilterOnlyInSecurityChain() {

    var filters = securityFilterChain.getFilters();

    assertThat(filters).contains(jwtAuthenticationFilter);

    assertThat(filters.stream().filter(JwtAuthenticationFilter.class::isInstance).count())
        .isEqualTo(1L);

    assertThat(filters.stream().map(filter -> filter.getClass().getSimpleName()).toList())
        .containsSubsequence(
            "SecurityContextHolderFilter",
            "AuthRateLimitFilter",
            "CsrfFilter",
            "JwtAuthenticationFilter",
            "AnonymousAuthenticationFilter",
            "ExceptionTranslationFilter",
            "AuthorizationFilter");

    assertThat(jwtAuthenticationFilterRegistration.getFilter()).isSameAs(jwtAuthenticationFilter);

    assertThat(jwtAuthenticationFilterRegistration.isEnabled()).isFalse();
  }

  @Test
  @DisplayName("正常なJWTで保護APIにアクセスでき認証情報をSessionへ保存しない")
  void authenticatesBearerRequestAndDoesNotPersistSession() throws Exception {

    mockJwtAuthentication();

    MvcResult result =
        mockMvc
            .perform(get(PRINCIPAL_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.userId").value(USER_ID))
            .andExpect(jsonPath("$.email").value(EMAIL))
            .andExpect(jsonPath("$.displayName").value(DISPLAY_NAME))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andReturn();

    assertThat(result.getRequest().getSession(false)).isNull();

    // 同一クライアントの次回リクエストでもTokenが必要である。
    mockMvc
        .perform(get(PRINCIPAL_URL))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verify(authenticatedUserService).load(USER_ID);
  }

  @Test
  @DisplayName("不正なJWTによる保護APIへのアクセスは401を返す")
  void rejectsInvalidJwt() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN))
        .thenThrow(new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID));

    mockMvc
        .perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("AUTH_ACCESS_TOKEN_INVALID"));

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verifyNoInteractions(authenticatedUserService);
  }

  @ParameterizedTest
  @CsvSource({
    "GET, /actuator/health",
    "GET, /api/auth/csrf",
    "POST, /api/auth/signup",
    "POST, /api/auth/verify-email",
    "POST, /api/auth/resend-verification-code",
    "POST, /api/auth/login",
    "POST, /api/auth/google/challenge",
    "POST, /api/auth/google/login",
    "POST, /api/auth/refresh",
    "POST, /api/auth/logout"
  })
  @DisplayName("公開APIでは不正なJWTが付与されてもJWT認証を実行しない")
  void skipsJwtAuthenticationOnPublicEndpoints(String method, String path) throws Exception {

    mockMvc
        .perform(
            request(HttpMethod.valueOf(method), path)
                .with(csrf().asHeader())
                .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
        .andExpect(status().isOk());

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @CsvSource({
    "POST, /actuator/health",
    "POST, /api/auth/csrf",
    "GET, /api/auth/signup",
    "GET, /api/auth/verify-email",
    "GET, /api/auth/resend-verification-code",
    "GET, /api/auth/login",
    "GET, /api/auth/google/challenge",
    "GET, /api/auth/google/login",
    "GET, /api/auth/refresh",
    "GET, /api/auth/logout"
  })
  @DisplayName("公開対象外のHTTP MethodにはJWT認証を適用する")
  void rejectsInvalidJwtOnNonPublicHttpMethods(String method, String path) throws Exception {

    mockMvc
        .perform(
            request(HttpMethod.valueOf(method), path)
                .with(csrf().asHeader())
                .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_ACCESS_TOKEN_INVALID"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("CSRFトークンがない保護POSTはJWT検証より先に拒否する")
  void rejectsProtectedPostBeforeJwtWhenCsrfIsMissing() throws Exception {

    mockMvc
        .perform(post(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/auth/google/challenge", "/api/auth/google/login"})
  @DisplayName("未認証ユーザーは有効なCSRFトークンでGoogle認証APIにアクセスできる")
  void allowsUnauthenticatedGoogleAuthenticationWithCsrf(String path) throws Exception {

    mockMvc
        .perform(post(path).with(csrf().asHeader()))
        .andExpect(status().isOk())
        .andExpect(content().string("OK"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/auth/google/challenge", "/api/auth/google/login"})
  @DisplayName("CSRFトークンがないGoogle認証リクエストを拒否する")
  void rejectsGoogleAuthenticationWithoutCsrf(String path) throws Exception {

    mockMvc
        .perform(post(path))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/auth/google/challenge", "/api/auth/google/login"})
  @DisplayName("不正なCSRFトークンによるGoogle認証リクエストを拒否する")
  void rejectsGoogleAuthenticationWithInvalidCsrf(String path) throws Exception {

    mockMvc
        .perform(post(path).with(csrf().asHeader().useInvalidToken()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/auth/google/challenge", "/api/auth/google/login"})
  @DisplayName("GETメソッドによるGoogle認証APIへの未認証アクセスを拒否する")
  void rejectsGetGoogleAuthenticationWithoutAuthentication(String path) throws Exception {

    mockMvc
        .perform(get(path))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("正常なJWTとCSRFトークンで保護POSTへアクセスできる")
  void allowsProtectedPostWithJwtAndCsrf() throws Exception {

    mockJwtAuthentication();

    mockMvc
        .perform(
            post(PROTECTED_URL)
                .with(csrf().asHeader())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN))
        .andExpect(status().isOk())
        .andExpect(content().string("OK"));

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verify(authenticatedUserService).load(USER_ID);
  }

  @Test
  @DisplayName("JWT認証済み会員のアクセス拒否は403を返す")
  void returnsForbiddenForAuthenticatedJwt() throws Exception {

    mockJwtAuthentication();

    mockMvc
        .perform(
            get("/test/security/access-denied")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verify(jwtTokenProvider).verifyAccessToken(ACCESS_TOKEN);

    verify(authenticatedUserService).load(USER_ID);
  }

  @Test
  @DisplayName("不正なAuthorization HeaderをJWT検証前に拒否する")
  void rejectsMalformedBearerHeader() throws Exception {

    mockMvc
        .perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, "Basic invalid-credentials"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_ACCESS_TOKEN_INVALID"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("会員情報取得時の内部障害では認証を許可しない")
  void rejectsAuthenticationWhenUserLookupFails() throws Exception {

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID))
        .thenThrow(new BusinessException(CommonErrorCode.INTERNAL_SERVER_ERROR));

    mockMvc
        .perform(get(PROTECTED_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"))
        .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
  }

  @Test
  @DisplayName("JWT認証対象外のログインAPIでもCSRF保護を維持する")
  void requiresCsrfForPublicLoginWithInvalidJwt() throws Exception {

    mockMvc
        .perform(post("/api/auth/login").header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @ParameterizedTest
  @CsvSource({
    "GET, /api/auth/me, 200, 200",
    "GET, /api/tenants/me, 200, 200",
    "POST, /api/tenants, 200, 403",
    "POST, /api/invitations/accept, 200, 200",
    "POST, /api/auth/tenant-context, 200, 200",
    "DELETE, /api/auth/tenant-context, 200, 200",
    "GET, /api/tenants/current, 403, 200",
    "PATCH, /api/tenants/current, 403, 200",
    "GET, /api/branches, 403, 200",
    "POST, /api/tasks, 403, 200",
    "GET, /api/reports, 403, 200",
    "GET, /api/community/posts, 403, 200",
    "POST, /api/invitations, 403, 200",
    "GET, /api/future-resource, 403, 200",
    "POST, /api/tenants/me, 403, 200",
    "GET, /api/invitations/accept, 403, 200",
    "POST, /api/invitations/accept/extra, 403, 200",
    "POST, /api/auth/me, 403, 200",
    "GET, /api/tenants/me/extra, 403, 200"
  })
  @DisplayName("HTTP Methodと認証Scopeに基づいてAPIアクセスを制御する")
  void enforcesScopeAccessPolicy(String method, String path, int accountStatus, int tenantStatus)
      throws Exception {

    assertScopeRequest(method, path, TenantContext.account(), accountStatus);

    assertScopeRequest(method, path, TenantContext.tenant(101L), tenantStatus);
  }

  @ParameterizedTest
  @CsvSource({
    "GET, /api/auth/me",
    "GET, /api/tenants/me",
    "POST, /api/tenants",
    "POST, /api/invitations/accept",
    "GET, /api/branches"
  })
  @DisplayName("Scope保護APIへの未認証アクセスは401を返す")
  void rejectsAnonymousScopeProtectedRequests(String method, String path) throws Exception {

    mockMvc
        .perform(request(HttpMethod.valueOf(method), path).with(csrf().asHeader()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @WithMockUser(authorities = {"SCOPE_ACCOUNT", "SCOPE_TENANT", "ROLE_HQ_ADMIN"})
  @DisplayName("認証済みPrincipalを持たない場合はAuthorityだけで許可しない")
  void rejectsAuthorityOnlyAuthentication() throws Exception {

    mockMvc
        .perform(get("/api/auth/me"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    mockMvc
        .perform(get("/api/branches"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    verifyNoInteractions(jwtTokenProvider, authenticatedUserService);
  }

  @Test
  @DisplayName("Scope認可Managerは不正な認証情報をFail Closedとする")
  void scopeManagerFailsClosed() {

    var manager = SecurityConfig.requireScopes(AuthScope.TENANT);

    var unauthenticated =
        UsernamePasswordAuthenticationToken.unauthenticated(AUTHENTICATED_USER, null);

    var incorrectPrincipal =
        UsernamePasswordAuthenticationToken.authenticated("unexpected-principal", null, List.of());

    var account =
        UsernamePasswordAuthenticationToken.authenticated(AUTHENTICATED_USER, null, List.of());

    AuthenticatedUser tenantPrincipal =
        new AuthenticatedUser(
            USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE, TenantContext.tenant(101L));

    var tenant =
        UsernamePasswordAuthenticationToken.authenticated(tenantPrincipal, null, List.of());

    assertThat(manager.authorize(() -> null, null).isGranted()).isFalse();

    assertThat(manager.authorize(() -> unauthenticated, null).isGranted()).isFalse();

    assertThat(manager.authorize(() -> incorrectPrincipal, null).isGranted()).isFalse();

    assertThat(manager.authorize(() -> account, null).isGranted()).isFalse();

    assertThat(manager.authorize(() -> tenant, null).isGranted()).isTrue();
  }

  private void assertScopeRequest(
      String method, String path, TenantContext tenantContext, int expectedStatus)
      throws Exception {

    VerifiedAccessToken verified =
        new VerifiedAccessToken(
            USER_ID,
            VERIFIED_TOKEN.tokenId(),
            ISSUED_AT,
            ISSUED_AT.plusSeconds(900),
            new AccessTokenContext(tenantContext, VERIFIED_TOKEN.context().sessionId()));

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN)).thenReturn(verified);

    when(authenticatedUserService.load(USER_ID)).thenReturn(AUTHENTICATED_USER);

    ResultActions result =
        mockMvc
            .perform(
                request(HttpMethod.valueOf(method), path)
                    .with(csrf().asHeader())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + ACCESS_TOKEN))
            .andExpect(status().is(expectedStatus));

    if (expectedStatus == 200) {

      String expectedTenantId =
          tenantContext.tenantId() == null ? "" : tenantContext.tenantId().toString();

      result
          .andExpect(jsonPath("$.scope").value(tenantContext.scope().name()))
          .andExpect(jsonPath("$.tenantId").value(expectedTenantId))
          .andExpect(jsonPath("$.userId").value(USER_ID));

    } else {

      result
          .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
          .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
          .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }
  }

  private void mockJwtAuthentication() {

    when(jwtTokenProvider.verifyAccessToken(ACCESS_TOKEN)).thenReturn(VERIFIED_TOKEN);

    when(authenticatedUserService.load(USER_ID)).thenReturn(AUTHENTICATED_USER);
  }

  @TestComponent
  @RestController
  static class TestController {

    @RequestMapping(
        path = {
          "/api/auth/me",
          "/api/auth/tenant-context",
          "/api/tenants",
          "/api/tenants/me",
          "/api/tenants/me/extra",
          "/api/tenants/current",
          "/api/invitations",
          "/api/invitations/accept",
          "/api/invitations/accept/extra",
          "/api/branches",
          "/api/tasks",
          "/api/reports",
          "/api/community/posts",
          "/api/future-resource"
        },
        method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PATCH, RequestMethod.DELETE})
    public Map<String, Object> scopeProtectedEndpoint(
        @AuthenticationPrincipal AuthenticatedUser principal) {

      return Map.of(
          "userId", principal.userId(),
          "scope", principal.scope().name(),
          "tenantId", principal.tenantId() == null ? "" : principal.tenantId().toString());
    }

    @GetMapping("/actuator/health")
    public Map<String, String> health() {
      return Map.of("status", "UP");
    }

    @GetMapping("/test/security/protected")
    public String getProtectedResource() {
      return "OK";
    }

    @PostMapping("/test/security/protected")
    public String createProtectedResource() {
      return "OK";
    }

    @PostMapping("/api/auth/resend-verification-code")
    public String resendVerificationCode() {
      return "OK";
    }

    @GetMapping("/test/security/authentication-error")
    public void authenticationError() {
      throw new BadCredentialsException("internal-authentication-error");
    }

    @GetMapping("/test/security/access-denied")
    public void accessDenied() {
      throw new AccessDeniedException("internal-access-denied-error");
    }

    @PostMapping("/api/auth/login")
    public String login() {

      return "OK";
    }

    @GetMapping("/test/security/principal")
    public Map<String, Object> getAuthenticatedPrincipal(
        @AuthenticationPrincipal AuthenticatedUser principal) {

      return Map.of(
          "userId", principal.userId(),
          "email", principal.email(),
          "displayName", principal.displayName(),
          "status", principal.status().name());
    }

    @GetMapping("/api/auth/csrf")
    public String csrfEndpoint() {

      return "OK";
    }

    @PostMapping({"/api/auth/signup", "/api/auth/verify-email"})
    public String publicAuthenticationEndpoint() {

      return "OK";
    }

    @PostMapping("/api/auth/refresh")
    public String refresh() {

      return "OK";
    }

    @PostMapping("/api/auth/logout")
    public String logout() {

      return "OK";
    }

    @PostMapping({"/api/auth/google/challenge", "/api/auth/google/login"})
    public String googleAuthentication() {

      return "OK";
    }
  }
}
