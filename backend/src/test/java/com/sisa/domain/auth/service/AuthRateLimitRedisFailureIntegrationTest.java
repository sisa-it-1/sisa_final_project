package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;

@SpringBootTest(
    properties = {"spring.data.redis.timeout=1s", "spring.data.redis.connect-timeout=1s"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("認証API Rate Limiting実Redis障害統合テスト")
class AuthRateLimitRedisFailureIntegrationTest {

  private static final String SIGNUP_URL = "/api/auth/signup";

  private static final String LOGIN_URL = "/api/auth/login";

  private static final String REFRESH_URL = "/api/auth/refresh";

  private static final String LOGOUT_URL = "/api/auth/logout";

  private final String email = "redis-failure-" + UUID.randomUUID() + "@example.com";

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired
  @Qualifier("redisContainer") private GenericContainer<?> redis;

  @MockitoSpyBean private AuthService authService;

  @MockitoSpyBean private LoginService loginService;

  @MockitoSpyBean private GoogleChallengeService googleChallengeService;

  @MockitoSpyBean private GoogleLoginService googleLoginService;

  @MockitoSpyBean private RefreshTokenService refreshTokenService;

  @MockitoSpyBean private LogoutService logoutService;

  @MockitoBean private VerificationMailService verificationMailService;

  @Test
  @DisplayName("実際のRedisタイムアウトおよび接続障害時に認証処理を拒否する")
  void failsClosedWhenActualRedisBecomesUnavailable() throws Exception {

    assertThat(redis.isRunning()).isTrue();

    assertThat(redisTemplate.hasKey("test:rate-limit:connection-check")).isFalse();

    // Redisコマンド処理を停止し、実際のタイムアウトを発生させる。
    var pauseResult = redis.execInContainer("redis-cli", "CLIENT", "PAUSE", "30000", "ALL");

    assertThat(pauseResult.getExitCode()).isZero();

    assertThat(pauseResult.getStdout().strip()).isEqualTo("OK");

    assertSignupUnavailable();

    assertLoginUnavailable();
    assertGoogleUnavailable("/api/auth/google/challenge", "");
    assertGoogleUnavailable("/api/auth/google/login", "{\"credential\":\"mock.google.id-token\"}");

    assertRefreshUnavailable();

    assertLogoutUnavailable();

    assertNoSideEffects();

    // テスト専用Redisコンテナを停止し、接続障害を発生させる。
    redis.stop();

    assertThat(redis.isRunning()).isFalse();

    assertSignupUnavailable();

    assertLoginUnavailable();
    assertGoogleUnavailable("/api/auth/google/challenge", "");
    assertGoogleUnavailable("/api/auth/google/login", "{\"credential\":\"mock.google.id-token\"}");

    assertRefreshUnavailable();

    assertLogoutUnavailable();

    assertNoSideEffects();
  }

  private void assertSignupUnavailable() throws Exception {

    String request =
        """
        {
          "email": "%s",
          "password": "TestPassword123!",
          "displayName": "テストユーザー"
        }
        """
            .formatted(email);

    mockMvc
        .perform(
            post(SIGNUP_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(jsonPath("$.detail").value("Authentication is temporarily unavailable."))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
  }

  private void assertLoginUnavailable() throws Exception {

    String request =
        """
        {
          "email": "%s",
          "password": "TestPassword123!"
        }
        """
            .formatted(email);

    mockMvc
        .perform(
            post(LOGIN_URL)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(jsonPath("$.detail").value("Authentication is temporarily unavailable."))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(
            result ->
                assertThat(
                        result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                            .noneMatch(value -> value.startsWith("refresh_token=")))
                    .isTrue());
  }

  private void assertGoogleUnavailable(String path, String body) throws Exception {
    mockMvc
        .perform(
            post(path)
                .with(csrf().asHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(jsonPath("$.nonce").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                    .noneMatch(
                        value ->
                            value.startsWith("refresh_token=")
                                || value.startsWith("google_auth_challenge=")));
  }

  private void assertRefreshUnavailable() throws Exception {

    mockMvc
        .perform(
            post(REFRESH_URL)
                .with(csrf().asHeader())
                .cookie(new Cookie("refresh_token", "A".repeat(43))))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                    .noneMatch(value -> value.startsWith("refresh_token=")));
  }

  private void assertLogoutUnavailable() throws Exception {

    mockMvc
        .perform(
            post(LOGOUT_URL)
                .with(csrf().asHeader())
                .cookie(new Cookie("refresh_token", "A".repeat(43))))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                    .noneMatch(value -> value.startsWith("refresh_token=")));
  }

  private void assertNoSideEffects() {

    verifyNoInteractions(
        authService,
        verificationMailService,
        loginService,
        refreshTokenService,
        logoutService,
        googleChallengeService,
        googleLoginService);

    Long userCount =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);

    Long credentialCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM local_credentials lc
            INNER JOIN users u ON lc.user_id = u.id
            WHERE u.email = ?
            """,
            Long.class,
            email);

    assertThat(userCount).isZero();

    assertThat(credentialCount).isZero();
  }
}
