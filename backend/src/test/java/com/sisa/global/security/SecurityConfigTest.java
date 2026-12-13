package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.global.error.GlobalExceptionHandler;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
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
  ClientIpResolver.class
})
@DisplayName("認証・認可基盤テスト")
class SecurityConfigTest {

  @Autowired private MockMvc mockMvc;

  @Autowired private PasswordEncoder passwordEncoder;

  @MockitoBean private AuthRateLimitService authRateLimitService;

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
  @DisplayName("ログインAPIの公開後も更新APIには認証が必要である")
  void doesNotExposeOtherAuthenticationEndpoints() throws Exception {

    mockMvc
        .perform(post("/api/auth/refresh").with(csrf().asHeader()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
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

  @TestComponent
  @RestController
  static class TestController {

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
  }
}
