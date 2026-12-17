package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.dto.request.LoginRequest;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitIdentifierHasher;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
    properties = {
      "app.auth.rate-limit.login.ip.max-requests=30",
      "app.auth.rate-limit.login.ip.window=1m",
      "app.auth.rate-limit.login.email.max-requests=5",
      "app.auth.rate-limit.login.email.window=5m"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DisplayName("ログインAPI・Token発行・Security統合テスト")
class LoginIntegrationTest {

  private static final String LOGIN_URL = "/api/auth/login";

  private static final String CSRF_URL = "/api/auth/csrf";

  private static final String RAW_PASSWORD = "TestPassword123!";

  private static final String WRONG_PASSWORD = "WrongPassword123!";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String IP_A = "192.0.2.101";

  private static final String IP_B = "192.0.2.102";

  private static final String REFRESH_COOKIE = "refresh_token";

  private static final String REFRESH_PREFIX = "auth:refresh-token:v3:";

  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";

  private static final String RATE_LIMIT_PREFIX = "auth:rate-limit:";

  private static final long REFRESH_TTL_SECONDS = 604800L;

  private static final long ACCESS_TTL_SECONDS = 900L;

  private final Set<String> fixtureEmails = new HashSet<>();

  private Set<String> originalRefreshKeys;

  private Set<String> originalFamilyKeys;

  private Set<String> originalRateLimitKeys;

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired private PasswordEncoder passwordEncoder;

  @Autowired private LoginService loginService;

  @Autowired private RefreshTokenService refreshTokenService;

  @Autowired private RefreshTokenHasher refreshTokenHasher;

  @Autowired private RateLimitIdentifierHasher identifierHasher;

  @Autowired private PlatformTransactionManager transactionManager;

  @MockitoSpyBean private JwtTokenProvider jwtTokenProvider;

  @MockitoSpyBean private RefreshTokenV3Repository refreshTokenRepository;

  @MockitoSpyBean private RefreshTokenCookieFactory refreshTokenCookieFactory;

  @BeforeEach
  void captureOriginalRedisState() {

    originalRefreshKeys = keys(REFRESH_PREFIX);

    originalFamilyKeys = keys(FAMILY_PREFIX);

    originalRateLimitKeys = keys(RATE_LIMIT_PREFIX);
  }

  @AfterEach
  void cleanUp() {

    try {

      deleteNewKeys(REFRESH_PREFIX, originalRefreshKeys);

      deleteNewKeys(FAMILY_PREFIX, originalFamilyKeys);

      deleteNewKeys(RATE_LIMIT_PREFIX, originalRateLimitKeys);

    } finally {

      for (String email : fixtureEmails) {

        List<Long> userIds =
            jdbcTemplate.queryForList("SELECT id FROM users WHERE email = ?", Long.class, email);

        for (Long userId : userIds) {

          jdbcTemplate.update("DELETE FROM oauth_accounts WHERE user_id = ?", userId);

          jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", userId);

          jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
        }
      }
    }
  }

  @Test
  @DisplayName("正常ログイン時に実際のJWTとRedis Refresh Tokenを発行する")
  void issuesActualTokensForActiveUser() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    CsrfPair csrfPair = issueCsrf();

    MvcResult result =
        mockMvc
            .perform(
                loginRequest(
                        IP_A, "  " + user.email().toUpperCase(Locale.ROOT) + "  ", RAW_PASSWORD)
                    .cookie(csrfPair.cookie())
                    .header("X-XSRF-TOKEN", csrfPair.token()))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.user.userId").value(user.id()))
            .andExpect(jsonPath("$.user.email").value(user.email()))
            .andExpect(jsonPath("$.user.displayName").value(DISPLAY_NAME))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.user.password").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.user.passwordHash").doesNotHaveJsonPath())
            .andReturn();

    SessionTokens tokens = extractTokens(result);

    assertStoredSession(user, tokens);

    String responseJson = result.getResponse().getContentAsString();

    assertThat(responseJson.contains(tokens.refreshToken())).isFalse();

    assertThat(newRefreshKeys()).hasSize(1);

    assertThat(newFamilyKeys()).hasSize(1);
  }

  @Test
  @DisplayName("存在しない会員は共通の認証失敗レスポンスを返す")
  void rejectsUnknownUser() throws Exception {

    assertLoginFailed(performLogin(IP_A, uniqueEmail(), RAW_PASSWORD));
  }

  @Test
  @DisplayName("パスワード不一致時はTokenを発行しない")
  void rejectsIncorrectPassword() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    assertLoginFailed(performLogin(IP_A, user.email(), WRONG_PASSWORD));
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"PENDING", "SUSPENDED"})
  @DisplayName("ACTIVE以外の会員はログインできない")
  void rejectsInactiveUsers(UserStatus userStatus) throws Exception {

    TestUser user = createUser(userStatus, true);

    assertLoginFailed(performLogin(IP_A, user.email(), RAW_PASSWORD));
  }

  @Test
  @DisplayName("Local認証情報が存在しない会員はログインできない")
  void rejectsUserWithoutLocalCredential() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, false);

    assertLoginFailed(performLogin(IP_A, user.email(), RAW_PASSWORD));
  }

  @Test
  @DisplayName("メール未認証のACTIVE会員をDB制約で拒否する")
  void rejectsInvalidActiveUserAtDatabaseLevel() {

    String email = uniqueEmail();

    fixtureEmails.add(email);

    assertThatThrownBy(
            () ->
                jdbcTemplate.update(
                    """
                INSERT INTO users (
                    email,
                    display_name,
                    status,
                    email_verified_at,
                    created_at,
                    updated_at
                )
                VALUES (?, ?, 'ACTIVE', NULL,
                        CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
                """,
                    email,
                    DISPLAY_NAME))
        .isInstanceOfSatisfying(
            DataAccessException.class,
            exception -> {
              Throwable cause = exception.getMostSpecificCause();

              assertThat(cause)
                  .isInstanceOfSatisfying(
                      SQLException.class,
                      sqlException -> {
                        assertThat(sqlException.getErrorCode()).isEqualTo(3819);

                        assertThat(sqlException.getSQLState()).isEqualTo("HY000");

                        assertThat(sqlException.getMessage())
                            .contains("chk_users_active_email_verified");
                      });
            });

    Long count =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);

    assertThat(count).isZero();
  }

  @Test
  @DisplayName("同一会員の複数ログインセッションは互いに独立している")
  void createsIndependentLoginSessions() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    SessionTokens first =
        extractTokens(
            performLogin(IP_A, user.email(), RAW_PASSWORD).andExpect(status().isOk()).andReturn());

    SessionTokens second =
        extractTokens(
            performLogin(IP_B, user.email(), RAW_PASSWORD).andExpect(status().isOk()).andReturn());

    VerifiedAccessToken firstAccess = jwtTokenProvider.verifyAccessToken(first.accessToken());

    VerifiedAccessToken secondAccess = jwtTokenProvider.verifyAccessToken(second.accessToken());

    VerifiedRefreshTokenV3 firstRefresh =
        refreshTokenService.verifyRefreshToken(first.refreshToken());

    VerifiedRefreshTokenV3 secondRefresh =
        refreshTokenService.verifyRefreshToken(second.refreshToken());

    assertThat(firstAccess.userId()).isEqualTo(user.id());

    assertThat(secondAccess.userId()).isEqualTo(user.id());

    assertThat(firstAccess.tokenId()).isNotEqualTo(secondAccess.tokenId());

    assertThat(first.refreshToken().equals(second.refreshToken())).isFalse();

    assertThat(firstRefresh.userId()).isEqualTo(user.id());

    assertThat(secondRefresh.userId()).isEqualTo(user.id());

    assertThat(firstRefresh.familyId()).isNotEqualTo(secondRefresh.familyId());

    assertThat(newRefreshKeys()).hasSize(2);

    assertThat(newFamilyKeys()).hasSize(2);

    assertThat(refreshTokenService.revokeRefreshToken(first.refreshToken())).isTrue();

    assertThatThrownBy(() -> refreshTokenService.verifyRefreshToken(first.refreshToken()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));

    assertThat(refreshTokenService.verifyRefreshToken(second.refreshToken()))
        .isEqualTo(secondRefresh);

    assertThat(newRefreshKeys()).hasSize(2);

    assertThat(newFamilyKeys()).hasSize(2);

    assertThat(redisTemplate.opsForValue().get(FAMILY_PREFIX + firstRefresh.familyId()))
        .contains("|REVOKED|");

    assertThat(redisTemplate.opsForValue().get(FAMILY_PREFIX + secondRefresh.familyId()))
        .contains("|ACTIVE|");
  }

  @Test
  @DisplayName("ログイン成功と失敗を合わせてメール単位の制限を適用する")
  void countsBothSuccessfulAndFailedLoginAttempts() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    performLogin(IP_A, user.email(), RAW_PASSWORD).andExpect(status().isOk());

    performLogin(IP_B, user.email().toUpperCase(Locale.ROOT), WRONG_PASSWORD)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_LOGIN_FAILED"));

    performLogin(IP_A, " " + user.email() + " ", RAW_PASSWORD).andExpect(status().isOk());

    performLogin(IP_A, user.email(), WRONG_PASSWORD).andExpect(status().isUnauthorized());

    performLogin(IP_B, user.email(), RAW_PASSWORD).andExpect(status().isOk());

    assertThat(newRefreshKeys()).hasSize(3);

    assertThat(newFamilyKeys()).hasSize(3);

    Set<String> refreshKeysBeforeRejection = keys(REFRESH_PREFIX);

    Set<String> familyKeysBeforeRejection = keys(FAMILY_PREFIX);

    assertRateLimited(performLogin(IP_B, user.email(), RAW_PASSWORD), 300);

    assertThat(keys(REFRESH_PREFIX)).isEqualTo(refreshKeysBeforeRejection);

    assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyKeysBeforeRejection);

    String key = rateLimitKey(AuthRateLimitEndpoint.LOGIN, RateLimitScope.EMAIL, user.email());

    assertThat(redisTemplate.opsForValue().get(key)).isEqualTo("5");

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 300000L);
  }

  @Test
  @DisplayName("同一IPからの31回目のログインリクエストを拒否する")
  void enforcesIpRateLimit() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    // メール単位の制限とは独立してIP制限を検証する。
    for (int i = 0; i < 30; i++) {

      performLogin(IP_A, uniqueEmail(), RAW_PASSWORD)
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("AUTH_LOGIN_FAILED"));
    }

    assertRateLimited(performLogin(IP_A, user.email(), RAW_PASSWORD), 60);

    String ipKey = rateLimitKey(AuthRateLimitEndpoint.LOGIN, RateLimitScope.IP, IP_A);

    assertThat(redisTemplate.opsForValue().get(ipKey)).isEqualTo("30");

    String emailKey = rateLimitKey(AuthRateLimitEndpoint.LOGIN, RateLimitScope.EMAIL, user.email());

    assertThat(redisTemplate.hasKey(emailKey)).isFalse();

    assertThat(newRefreshKeys()).isEmpty();

    assertThat(newFamilyKeys()).isEmpty();

    // 別IPからの正常ログインは許可される。
    performLogin(IP_B, user.email(), RAW_PASSWORD).andExpect(status().isOk());

    assertThat(newRefreshKeys()).hasSize(1);

    assertThat(newFamilyKeys()).hasSize(1);
  }

  @Test
  @Timeout(60)
  @DisplayName("同時ログインでもメール単位の制限を超えてTokenを発行しない")
  void enforcesEmailLimitDuringConcurrentLogins() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    int requestCount = 8;

    var executor = Executors.newFixedThreadPool(requestCount);

    CountDownLatch ready = new CountDownLatch(requestCount);

    CountDownLatch start = new CountDownLatch(1);

    try {

      List<Callable<MvcResult>> tasks = new ArrayList<>();

      for (int i = 0; i < requestCount; i++) {

        tasks.add(
            () -> {
              ready.countDown();

              if (!start.await(10, TimeUnit.SECONDS)) {

                throw new IllegalStateException("Concurrent login start timed out.");
              }

              return performLogin(IP_A, user.email(), RAW_PASSWORD).andReturn();
            });
      }

      var futures = tasks.stream().map(executor::submit).toList();

      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      List<Integer> responseStatuses = new ArrayList<>();

      for (var future : futures) {

        MvcResult result = future.get(30, TimeUnit.SECONDS);

        int responseStatus = result.getResponse().getStatus();

        responseStatuses.add(responseStatus);

        if (responseStatus == 200) {

          SessionTokens tokens = extractTokens(result);

          assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken()).userId())
              .isEqualTo(user.id());

        } else {

          assertThat(responseStatus).isEqualTo(429);

          assertNoTokens(result);

          assertThat(result.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotBlank();
        }
      }

      assertThat(responseStatuses)
          .containsExactlyInAnyOrder(200, 200, 200, 200, 200, 429, 429, 429);

      assertThat(newRefreshKeys()).hasSize(5);

      assertThat(newFamilyKeys()).hasSize(5);

      String key = rateLimitKey(AuthRateLimitEndpoint.LOGIN, RateLimitScope.EMAIL, user.email());

      assertThat(redisTemplate.opsForValue().get(key)).isEqualTo("5");

    } finally {

      start.countDown();

      executor.shutdownNow();

      assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  @DisplayName("ログイン制限は会員登録APIの制限に影響しない")
  void isolatesLoginAndSignupCounters() throws Exception {

    String email = uniqueEmail();

    for (int i = 0; i < 5; i++) {

      performLogin(IP_A, email, RAW_PASSWORD).andExpect(status().isUnauthorized());
    }

    assertRateLimited(performLogin(IP_A, email, RAW_PASSWORD), 300);

    String loginKey = rateLimitKey(AuthRateLimitEndpoint.LOGIN, RateLimitScope.EMAIL, email);

    String signupKey = rateLimitKey(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, email);

    String signupIpKey = rateLimitKey(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, IP_A);

    assertThat(redisTemplate.opsForValue().get(loginKey)).isEqualTo("5");

    assertThat(redisTemplate.hasKey(signupKey)).isFalse();

    assertThat(redisTemplate.hasKey(signupIpKey)).isFalse();
  }

  @Test
  @DisplayName("不正なJSONと入力値はメール単位の制限を消費しない")
  void skipsEmailCounterForInvalidRequests() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    CsrfPair csrfPair = issueCsrf();

    mockMvc
        .perform(
            post(LOGIN_URL)
                .with(
                    request -> {
                      request.setRemoteAddr(IP_A);

                      return request;
                    })
                .cookie(csrfPair.cookie())
                .header("X-XSRF-TOKEN", csrfPair.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"))
        .andExpect(result -> assertNoTokens(result));

    performLogin(IP_A, user.email(), "x")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"))
        .andExpect(result -> assertNoTokens(result));

    assertEmailCounterAbsent(user.email());

    assertThat(newRefreshKeys()).isEmpty();

    assertThat(newFamilyKeys()).isEmpty();
  }

  @Test
  @DisplayName("異なるCSRF CookieとHeaderの組み合わせを拒否する")
  void rejectsMismatchedActualCsrfToken() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    CsrfPair first = issueCsrf();

    CsrfPair second = issueCsrf();

    mockMvc
        .perform(
            loginRequest(IP_A, user.email(), RAW_PASSWORD)
                .cookie(first.cookie())
                .header("X-XSRF-TOKEN", second.token()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(result -> assertNoTokens(result));

    assertEmailCounterAbsent(user.email());

    assertThat(newRefreshKeys()).isEmpty();

    assertThat(newFamilyKeys()).isEmpty();
  }

  @Test
  @DisplayName("実際のCSRF CookieがあってもHeaderがなければ拒否する")
  void rejectsMissingActualCsrfHeader() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    CsrfPair csrfPair = issueCsrf();

    mockMvc
        .perform(loginRequest(IP_A, user.email(), RAW_PASSWORD).cookie(csrfPair.cookie()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(result -> assertNoTokens(result));

    assertEmailCounterAbsent(user.email());

    assertThat(newRefreshKeys()).isEmpty();

    assertThat(newFamilyKeys()).isEmpty();
  }

  @Test
  @DisplayName("既存DBトランザクション内でのログイン処理を拒否する")
  void rejectsLoginInsideExistingTransaction() {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transactionTemplate.executeWithoutResult(
                    transaction ->
                        loginService.login(new LoginRequest(user.email(), RAW_PASSWORD))))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertThat(newRefreshKeys()).isEmpty();

    assertThat(newFamilyKeys()).isEmpty();
  }

  @Test
  @DisplayName("Token発行時にはDBトランザクションが終了している")
  void issuesTokensOutsideDatabaseTransaction() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

              return invocation.callRealMethod();
            })
        .when(jwtTokenProvider)
        .issueAccessToken(
            org.mockito.ArgumentMatchers.eq(user.id()), any(AccessTokenContext.class));

    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

              return invocation.callRealMethod();
            })
        .when(refreshTokenRepository)
        .saveInitial(any(), any());

    SessionTokens tokens =
        extractTokens(
            performLogin(IP_A, user.email(), RAW_PASSWORD).andExpect(status().isOk()).andReturn());

    assertStoredSession(user, tokens);
  }

  @Test
  @DisplayName("Cookie生成失敗時に実際のRedis Refresh Tokenを失効させる")
  void revokesStoredRefreshTokenWhenCookieCreationFails() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE, true);

    String sensitiveMarker = "SENSITIVE-TEST-DETAIL";

    doAnswer(
            invocation -> {

              // Cookie生成時点ではTokenとFamilyが保存済みである。
              assertThat(newRefreshKeys()).hasSize(1);

              assertThat(newFamilyKeys()).hasSize(1);

              throw new IllegalStateException(sensitiveMarker);
            })
        .when(refreshTokenCookieFactory)
        .create(any());

    MvcResult result =
        performLogin(IP_A, user.email(), RAW_PASSWORD)
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("AUTH_LOGIN_OPERATION_FAILED"))
            .andExpect(jsonPath("$.detail").value("Login operation failed."))
            .andExpect(response -> assertNoTokens(response))
            .andReturn();

    assertThat(result.getResponse().getContentAsString().contains(sensitiveMarker)).isFalse();

    assertThat(newRefreshKeys()).hasSize(1);

    Set<String> newFamilies = newFamilyKeys();

    assertThat(newFamilies).hasSize(1);

    assertThat(redisTemplate.opsForValue().get(newFamilies.iterator().next()))
        .contains("|REVOKED|");
  }

  private TestUser createUser(UserStatus userStatus, boolean withLocalCredential) {

    String email = uniqueEmail();

    fixtureEmails.add(email);

    Timestamp verifiedAt = userStatus == UserStatus.PENDING ? null : Timestamp.from(Instant.now());

    jdbcTemplate.update(
        """
        INSERT INTO users (
            email,
            display_name,
            status,
            email_verified_at,
            created_at,
            updated_at
        )
        VALUES (?, ?, ?, ?,
                CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
        email,
        DISPLAY_NAME,
        userStatus.name(),
        verifiedAt);

    Long userId =
        jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);

    assertThat(userId).isNotNull().isPositive();

    if (withLocalCredential) {

      jdbcTemplate.update(
          """
          INSERT INTO local_credentials (
              user_id,
              password_hash,
              created_at,
              updated_at
          )
          VALUES (?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
          """,
          userId,
          passwordEncoder.encode(RAW_PASSWORD));
    }

    return new TestUser(userId, email);
  }

  private ResultActions performLogin(String ip, String email, String password) throws Exception {

    CsrfPair csrfPair = issueCsrf();

    return mockMvc.perform(
        loginRequest(ip, email, password)
            .cookie(csrfPair.cookie())
            .header("X-XSRF-TOKEN", csrfPair.token()));
  }

  private MockHttpServletRequestBuilder loginRequest(String ip, String email, String password) {

    String body =
        """
        {
          "email": "%s",
          "password": "%s"
        }
        """
            .formatted(email, password);

    return post(LOGIN_URL)
        .with(
            request -> {
              request.setRemoteAddr(ip);

              return request;
            })
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private CsrfPair issueCsrf() throws Exception {

    MvcResult result =
        mockMvc
            .perform(get(CSRF_URL))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
            .andExpect(jsonPath("$.parameterName").value("_csrf"))
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();

    Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");

    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");

    assertThat(cookie).isNotNull();

    assertThat(cookie.isHttpOnly()).isTrue();

    assertThat(cookie.getPath()).isEqualTo("/");

    assertThat(cookie.getValue().isBlank()).isFalse();

    assertThat(token.isBlank()).isFalse();

    return new CsrfPair(cookie, token);
  }

  private SessionTokens extractTokens(MvcResult result) throws Exception {

    String json = result.getResponse().getContentAsString();

    String accessToken = JsonPath.read(json, "$.accessToken");

    assertThat((String) JsonPath.read(json, "$.scope")).isEqualTo("ACCOUNT");

    java.util.Map<String, Object> responseBody = JsonPath.read(json, "$");

    assertThat(responseBody)
        .containsKey("tenantId")
        .doesNotContainKeys("tenantContext", "sid", "sessionId", "familyId");

    assertThat(responseBody.get("tenantId")).isNull();

    Number expiresIn = JsonPath.read(json, "$.expiresIn");

    String cookieHeader =
        result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
            .filter(value -> value.startsWith(REFRESH_COOKIE + "="))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Refresh Token Cookie was not issued."));

    String[] attributes = cookieHeader.split(";\\s*");

    String refreshToken = attributes[0].substring((REFRESH_COOKIE + "=").length());

    List<String> cookieAttributes = List.of(attributes).subList(1, attributes.length);

    assertThat(cookieAttributes).contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/api/auth");

    assertThat(cookieAttributes.stream().noneMatch(value -> value.startsWith("Domain="))).isTrue();

    long maxAge =
        cookieAttributes.stream()
            .filter(value -> value.startsWith("Max-Age="))
            .map(value -> value.substring("Max-Age=".length()))
            .mapToLong(Long::parseLong)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Cookie Max-Age was not set."));

    assertThat(maxAge).isPositive().isLessThanOrEqualTo(REFRESH_TTL_SECONDS);

    assertThat(expiresIn.longValue()).isPositive().isLessThanOrEqualTo(ACCESS_TTL_SECONDS);

    assertThat(refreshToken.matches("[A-Za-z0-9_-]{43}")).isTrue();

    assertThat(accessToken.split("\\.").length).isEqualTo(3);

    return new SessionTokens(accessToken, refreshToken, expiresIn.longValue(), maxAge);
  }

  private void assertStoredSession(TestUser user, SessionTokens tokens) {

    VerifiedAccessToken access = jwtTokenProvider.verifyAccessToken(tokens.accessToken());

    assertThat(access.userId()).isEqualTo(user.id());

    assertThat(access.tokenId()).isNotBlank();

    assertThat(Duration.between(access.issuedAt(), access.expiresAt()).toSeconds())
        .isEqualTo(ACCESS_TTL_SECONDS);

    VerifiedRefreshTokenV3 refresh = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    assertThat(refresh.userId()).isEqualTo(user.id());

    assertThat(refresh.familyId()).isNotNull();

    assertThat(access.context().sessionId()).isEqualTo(refresh.familyId());

    assertThat(access.context().tenantContext())
        .isEqualTo(TenantContext.account())
        .isEqualTo(refresh.tenantContext());

    assertThat(Duration.between(refresh.issuedAt(), refresh.expiresAt()).toSeconds())
        .isEqualTo(REFRESH_TTL_SECONDS);

    String tokenHash = refreshTokenHasher.hash(tokens.refreshToken());

    String key = REFRESH_PREFIX + tokenHash;

    String familyKey = FAMILY_PREFIX + refresh.familyId();

    assertThat(tokenHash.matches("[0-9a-f]{64}")).isTrue();

    assertThat(redisTemplate.hasKey(key)).isTrue();

    assertThat(redisTemplate.hasKey(familyKey)).isTrue();

    assertThat(redisTemplate.hasKey(REFRESH_PREFIX + tokens.refreshToken())).isFalse();

    String metadata = redisTemplate.opsForValue().get(key);

    assertThat(metadata).isNotNull().doesNotContain(tokens.refreshToken());

    assertThat(metadata.split("\\|", -1))
        .containsExactly(
            refresh.familyId().toString(),
            "ACTIVE",
            Long.toString(refresh.issuedAt().toEpochMilli()),
            Long.toString(refresh.expiresAt().toEpochMilli()));

    String family = redisTemplate.opsForValue().get(familyKey);

    assertThat(family).isNotNull().doesNotContain(tokens.refreshToken());

    assertThat(family.split("\\|", -1))
        .containsExactly(
            user.id().toString(),
            refresh.familyId().toString(),
            "ACTIVE",
            tokenHash,
            Long.toString(refresh.issuedAt().toEpochMilli()),
            Long.toString(refresh.expiresAt().toEpochMilli()),
            "ACCOUNT",
            "-");

    assertThat(redisTemplate.hasKey("auth:refresh-token:v1:" + tokenHash)).isFalse();

    Long ttl = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);

    Long familyTtl = redisTemplate.getExpire(familyKey, TimeUnit.MILLISECONDS);

    assertThat(ttl).isPositive();

    assertThat(familyTtl).isPositive();

    // JVMとRedisの時刻差による相対TTLの誤差を避け、
    // 保存された絶対有効期限を厳密に検証する。
    DefaultRedisScript<Long> expirationScript = new DefaultRedisScript<>();

    expirationScript.setScriptText("return redis.call('PEXPIRETIME', KEYS[1])");

    expirationScript.setResultType(Long.class);

    Long tokenExpiration = redisTemplate.execute(expirationScript, List.of(key));

    Long familyExpiration = redisTemplate.execute(expirationScript, List.of(familyKey));

    long expectedExpiration = refresh.expiresAt().toEpochMilli();

    assertThat(tokenExpiration).isEqualTo(expectedExpiration);

    assertThat(familyExpiration).isEqualTo(expectedExpiration);

    // Cookieの有効期間は発行されたTokenの有効期間を超えない。
    assertThat(tokens.cookieMaxAge())
        .isLessThanOrEqualTo(Duration.between(refresh.issuedAt(), refresh.expiresAt()).toSeconds());
  }

  private void assertLoginFailed(ResultActions actions) throws Exception {

    actions
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.code").value("AUTH_LOGIN_FAILED"))
        .andExpect(jsonPath("$.detail").value("Invalid email or password."))
        .andExpect(result -> assertNoTokens(result));

    assertThat(newRefreshKeys()).isEmpty();

    assertThat(newFamilyKeys()).isEmpty();
  }

  private void assertRateLimited(ResultActions actions, long maximumRetryAfter) throws Exception {

    MvcResult result =
        actions
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andExpect(response -> assertNoTokens(response))
            .andReturn();

    long retryAfter = Long.parseLong(result.getResponse().getHeader(HttpHeaders.RETRY_AFTER));

    assertThat(retryAfter).isPositive().isLessThanOrEqualTo(maximumRetryAfter);
  }

  private static void assertNoTokens(MvcResult result) throws Exception {

    jsonPath("$.accessToken").doesNotHaveJsonPath().match(result);

    jsonPath("$.refreshToken").doesNotHaveJsonPath().match(result);

    assertThat(
            result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .noneMatch(value -> value.startsWith(REFRESH_COOKIE + "=")))
        .isTrue();
  }

  private void assertEmailCounterAbsent(String email) {

    String key = rateLimitKey(AuthRateLimitEndpoint.LOGIN, RateLimitScope.EMAIL, email);

    assertThat(redisTemplate.hasKey(key)).isFalse();
  }

  private String rateLimitKey(
      AuthRateLimitEndpoint endpoint, RateLimitScope scope, String identifier) {

    return RATE_LIMIT_PREFIX
        + scope.getKey()
        + ":"
        + endpoint.getKey()
        + ":"
        + identifierHasher.hash(endpoint, scope, identifier);
  }

  private Set<String> keys(String prefix) {

    Set<String> found = redisTemplate.keys(prefix + "*");

    return found == null ? new HashSet<>() : new HashSet<>(found);
  }

  private Set<String> newRefreshKeys() {

    Set<String> result = keys(REFRESH_PREFIX);

    result.removeAll(originalRefreshKeys);

    return result;
  }

  private Set<String> newFamilyKeys() {

    Set<String> result = keys(FAMILY_PREFIX);

    result.removeAll(originalFamilyKeys);

    return result;
  }

  private void deleteNewKeys(String prefix, Set<String> originalKeys) {

    if (originalKeys == null) {

      return;
    }

    Set<String> created = keys(prefix);

    created.removeAll(originalKeys);

    if (!created.isEmpty()) {

      redisTemplate.delete(created);
    }
  }

  private static String uniqueEmail() {

    return "login-integration-" + UUID.randomUUID() + "@example.com";
  }

  private record TestUser(Long id, String email) {}

  private record CsrfPair(Cookie cookie, String token) {

    @Override
    public String toString() {

      return "CsrfPair[REDACTED]";
    }
  }

  private record SessionTokens(
      String accessToken, String refreshToken, long accessExpiresIn, long cookieMaxAge) {

    @Override
    public String toString() {

      return "SessionTokens[REDACTED]";
    }
  }
}
