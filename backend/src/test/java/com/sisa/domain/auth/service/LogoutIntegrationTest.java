package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.repository.RefreshTokenInitialSaveStatus;
import com.sisa.domain.auth.repository.RefreshTokenV2Repository;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.token.RefreshTokenFamilyMetadata;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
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
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
    properties = {
      "app.auth.rate-limit.logout.ip.max-requests=8",
      "app.auth.rate-limit.logout.ip.window=1m"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DisplayName("ログアウトAPI・MySQL・Redis統合テスト")
class LogoutIntegrationTest {

  private static final String CSRF_URL = "/api/auth/csrf";

  private static final String LOGIN_URL = "/api/auth/login";

  private static final String REFRESH_URL = "/api/auth/refresh";

  private static final String LOGOUT_URL = "/api/auth/logout";

  private static final String ME_URL = "/api/auth/me";

  private static final String CSRF_COOKIE = "XSRF-TOKEN";

  private static final String CSRF_HEADER = "X-XSRF-TOKEN";

  private static final String REFRESH_COOKIE = "refresh_token";

  private static final String RAW_PASSWORD = "TestPassword123!";

  private static final String DISPLAY_NAME = "ログアウトテストユーザー";

  private static final String IP_A = "192.0.2.161";

  private static final String IP_B = "192.0.2.162";

  private static final String TOKEN_PREFIX = "auth:refresh-token:v3:";

  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";

  private static final String RATE_LIMIT_PREFIX = "auth:rate-limit:";

  private static final int LOGOUT_IP_LIMIT = 8;

  private static final DefaultRedisScript<Long> EXPIRATION_SCRIPT =
      new DefaultRedisScript<>("return redis.call('PEXPIRETIME', KEYS[1])", Long.class);

  private final Set<String> fixtureEmails = new HashSet<>();

  private Set<String> originalTokenKeys;

  private Set<String> originalFamilyKeys;

  private Set<String> originalRateLimitKeys;

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired private PasswordEncoder passwordEncoder;

  @Autowired private JwtTokenProvider jwtTokenProvider;

  @Autowired private LogoutService logoutService;

  @Autowired private RefreshTokenService refreshTokenService;

  @Autowired private RefreshTokenGenerator refreshTokenGenerator;

  @Autowired private RefreshTokenHasher refreshTokenHasher;

  @Autowired private PlatformTransactionManager transactionManager;

  @MockitoSpyBean private RefreshTokenV3Repository refreshTokenRepository;

  @BeforeEach
  void captureOriginalRedisState() {

    originalTokenKeys = keys(TOKEN_PREFIX);

    originalFamilyKeys = keys(FAMILY_PREFIX);

    originalRateLimitKeys = keys(RATE_LIMIT_PREFIX);
  }

  @AfterEach
  void cleanUp() {

    try {

      deleteNewKeys(TOKEN_PREFIX, originalTokenKeys);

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

      fixtureEmails.clear();
    }
  }

  @Test
  @DisplayName("ログイン後のログアウトでFamilyを失効しToken更新を拒否する")
  void completesLoginLogoutAndRejectsRefresh() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    VerifiedAccessToken accessBefore = jwtTokenProvider.verifyAccessToken(tokens.accessToken());

    FamilySnapshot before = snapshot(tokens.refreshToken(), metadata.familyId());

    Set<String> tokenKeysBefore = keys(TOKEN_PREFIX);

    Set<String> familyKeysBefore = keys(FAMILY_PREFIX);

    assertMe(user, tokens.accessToken());

    assertLogoutSuccess(performLogout(tokens.refreshToken(), IP_A));

    // Refresh Tokenの記録と絶対有効期限を維持する。
    assertFamilyRevoked(metadata);

    FamilySnapshot after = snapshot(tokens.refreshToken(), metadata.familyId());

    assertThat(after.tokenRecord()).isEqualTo(before.tokenRecord());

    assertThat(after.tokenExpiresAt()).isEqualTo(before.tokenExpiresAt());

    assertThat(after.familyExpiresAt()).isEqualTo(before.familyExpiresAt());

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(tokenKeysBefore);

    assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyKeysBefore);

    assertInvalidStoredToken(tokens.refreshToken());

    assertInvalidRefresh(performRefresh(tokens.refreshToken(), IP_A));

    // Access Tokenはステートレスのため有効期限まで利用できる。
    assertThat(jwtTokenProvider.verifyAccessToken(tokens.accessToken())).isEqualTo(accessBefore);

    assertMe(user, tokens.accessToken());

    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM users WHERE id = ?", String.class, user.id()))
        .isEqualTo("ACTIVE");

    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM local_credentials WHERE user_id = ?", Long.class, user.id()))
        .isEqualTo(1L);

    assertNoRawTokenStored(tokens.refreshToken(), metadata.familyId());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Rotation後はACTIVEまたはUSED Tokenで対象Familyのみ失効する")
  void revokesOnlyTargetFamilyAfterRotation(boolean useOldToken) throws Exception {

    TestUser user = createActiveUser();

    SessionTokens initial = login(user, IP_A);

    SessionTokens independent = login(user, IP_B);

    VerifiedRefreshTokenV3 initialMetadata =
        refreshTokenService.verifyRefreshToken(initial.refreshToken());

    VerifiedRefreshTokenV3 independentMetadata =
        refreshTokenService.verifyRefreshToken(independent.refreshToken());

    SessionTokens rotated = refresh(initial.refreshToken(), IP_A);

    VerifiedRefreshTokenV3 rotatedMetadata =
        refreshTokenService.verifyRefreshToken(rotated.refreshToken());

    assertThat(initialMetadata.familyId())
        .isEqualTo(rotatedMetadata.familyId())
        .isNotEqualTo(independentMetadata.familyId());

    assertThat(initialMetadata.expiresAt()).isEqualTo(rotatedMetadata.expiresAt());

    assertThat(redisTemplate.opsForValue().get(tokenKey(initial.refreshToken())))
        .contains("|USED|");

    assertThat(redisTemplate.opsForValue().get(tokenKey(rotated.refreshToken())))
        .contains("|ACTIVE|");

    FamilySnapshot oldBefore = snapshot(initial.refreshToken(), initialMetadata.familyId());

    FamilySnapshot currentBefore = snapshot(rotated.refreshToken(), initialMetadata.familyId());

    FamilySnapshot independentBefore =
        snapshot(independent.refreshToken(), independentMetadata.familyId());

    Set<String> tokenKeysBefore = keys(TOKEN_PREFIX);

    Set<String> familyKeysBefore = keys(FAMILY_PREFIX);

    String logoutToken = useOldToken ? initial.refreshToken() : rotated.refreshToken();

    assertLogoutSuccess(performLogout(logoutToken, IP_A));

    assertFamilyRevoked(initialMetadata);

    FamilySnapshot oldAfter = snapshot(initial.refreshToken(), initialMetadata.familyId());

    FamilySnapshot currentAfter = snapshot(rotated.refreshToken(), initialMetadata.familyId());

    assertThat(oldAfter.tokenRecord()).isEqualTo(oldBefore.tokenRecord());

    assertThat(currentAfter.tokenRecord()).isEqualTo(currentBefore.tokenRecord());

    assertThat(oldAfter.tokenExpiresAt()).isEqualTo(oldBefore.tokenExpiresAt());

    assertThat(currentAfter.tokenExpiresAt()).isEqualTo(currentBefore.tokenExpiresAt());

    assertThat(currentAfter.familyExpiresAt()).isEqualTo(currentBefore.familyExpiresAt());

    assertInvalidStoredToken(initial.refreshToken());

    assertInvalidStoredToken(rotated.refreshToken());

    assertInvalidRefresh(performRefresh(initial.refreshToken(), IP_A));

    assertInvalidRefresh(performRefresh(rotated.refreshToken(), IP_A));

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(tokenKeysBefore);

    assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyKeysBefore);

    // 同一会員の別ログインFamilyには影響しない。
    assertThat(snapshot(independent.refreshToken(), independentMetadata.familyId()))
        .isEqualTo(independentBefore);

    assertThat(refreshTokenService.verifyRefreshToken(independent.refreshToken()))
        .isEqualTo(independentMetadata);

    SessionTokens independentNext = refresh(independent.refreshToken(), IP_B);

    assertThat(refreshTokenService.verifyRefreshToken(independentNext.refreshToken()).familyId())
        .isEqualTo(independentMetadata.familyId());

    assertMe(user, independentNext.accessToken());
  }

  @Test
  @DisplayName("同じCookieによる繰り返しログアウトは冪等である")
  void allowsRepeatedLogoutWithoutChangingExpiration() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    assertLogoutSuccess(performLogout(tokens.refreshToken(), IP_A));

    assertFamilyRevoked(metadata);

    FamilySnapshot revoked = snapshot(tokens.refreshToken(), metadata.familyId());

    Set<String> tokenKeysAfterFirst = keys(TOKEN_PREFIX);

    Set<String> familyKeysAfterFirst = keys(FAMILY_PREFIX);

    assertLogoutSuccess(performLogout(tokens.refreshToken(), IP_A));

    assertLogoutSuccess(performLogout(null, IP_A));

    assertThat(snapshot(tokens.refreshToken(), metadata.familyId())).isEqualTo(revoked);

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(tokenKeysAfterFirst);

    assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyKeysAfterFirst);

    assertInvalidStoredToken(tokens.refreshToken());

    assertInvalidRefresh(performRefresh(tokens.refreshToken(), IP_A));
  }

  @ParameterizedTest
  @ValueSource(strings = {"MISSING", "EMPTY", "MALFORMED", "DUPLICATE", "NON_COOKIE", "UNKNOWN"})
  @DisplayName("Familyを特定できない場合は既存Familyを変更せず正常終了する")
  void preservesExistingFamilyForUnusableCookie(String scenario) throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    FamilySnapshot before = snapshot(tokens.refreshToken(), metadata.familyId());

    Set<String> tokenKeysBefore = keys(TOKEN_PREFIX);

    Set<String> familyKeysBefore = keys(FAMILY_PREFIX);

    MockHttpServletRequestBuilder request = requestWithCsrf(LOGOUT_URL, null, IP_A);

    String unknownToken = refreshTokenGenerator.generate();

    assertThat(redisTemplate.hasKey(tokenKey(unknownToken))).isFalse();

    switch (scenario) {
      case "MISSING" -> {
        // Refresh Token Cookieを送信しない。
      }

      case "EMPTY" -> request.cookie(new Cookie(REFRESH_COOKIE, ""));

      case "MALFORMED" -> request.cookie(new Cookie(REFRESH_COOKIE, "invalid-token"));

      case "DUPLICATE" ->
          request.cookie(
              new Cookie(REFRESH_COOKIE, tokens.refreshToken()),
              new Cookie(REFRESH_COOKIE, unknownToken));

      case "NON_COOKIE" ->
          request
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.refreshToken())
              .header("X-Refresh-Token", tokens.refreshToken())
              .param("refreshToken", tokens.refreshToken())
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"refreshToken\":\"" + tokens.refreshToken() + "\"}");

      case "UNKNOWN" -> request.cookie(new Cookie(REFRESH_COOKIE, unknownToken));

      default -> throw new IllegalArgumentException("Unsupported Logout scenario.");
    }

    assertLogoutSuccess(mockMvc.perform(request));

    assertThat(snapshot(tokens.refreshToken(), metadata.familyId())).isEqualTo(before);

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(tokenKeysBefore);

    assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyKeysBefore);

    if ("UNKNOWN".equals(scenario)) {

      verify(refreshTokenRepository, times(1))
          .revokeFamily(eq(refreshTokenHasher.hash(unknownToken)), any(Instant.class));

    } else {

      // Cookieの欠落・不正形式・重複時はFamily失効処理を行わない。
      verify(refreshTokenRepository, never()).revokeFamily(anyString(), any(Instant.class));
    }

    assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken())).isEqualTo(metadata);
  }

  @Test
  @DisplayName("Redis上で有効期限が終了したTokenでも正常終了する")
  void allowsLogoutForExpiredToken() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    String tokenKey = tokenKey(tokens.refreshToken());

    String familyKey = familyKey(metadata.familyId());

    assertThat(redisTemplate.expireAt(tokenKey, Date.from(Instant.EPOCH))).isTrue();

    assertThat(redisTemplate.expireAt(familyKey, Date.from(Instant.EPOCH))).isTrue();

    assertThat(redisTemplate.hasKey(tokenKey)).isFalse();

    assertThat(redisTemplate.hasKey(familyKey)).isFalse();

    assertLogoutSuccess(performLogout(tokens.refreshToken(), IP_A));

    assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).isEmpty();

    assertThat(newKeys(FAMILY_PREFIX, originalFamilyKeys)).isEmpty();

    assertInvalidRefresh(performRefresh(tokens.refreshToken(), IP_A));
  }

  @Test
  @DisplayName("CSRF検証失敗時はFamilyおよびTokenを変更しない")
  void preservesFamilyWhenCsrfValidationFails() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    FamilySnapshot before = snapshot(tokens.refreshToken(), metadata.familyId());

    CsrfPair csrf = issueCsrf();

    mockMvc
        .perform(
            postAt(LOGOUT_URL, IP_A)
                .cookie(csrf.cookie(), new Cookie(REFRESH_COOKIE, tokens.refreshToken()))
                .header(CSRF_HEADER, "invalid-csrf-token"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(LogoutIntegrationTest::assertNoRefreshCookie);

    verify(refreshTokenRepository, never()).revokeFamily(anyString(), any(Instant.class));

    assertThat(snapshot(tokens.refreshToken(), metadata.familyId())).isEqualTo(before);

    assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken())).isEqualTo(metadata);
  }

  @Test
  @DisplayName("Logout IP制限超過時はFamilyを失効しない")
  void preservesFamilyWhenRateLimitIsExceeded() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    FamilySnapshot before = snapshot(tokens.refreshToken(), metadata.familyId());

    for (int index = 0; index < LOGOUT_IP_LIMIT; index++) {

      assertLogoutSuccess(performLogout(null, IP_A));
    }

    MvcResult rejected =
        performLogout(tokens.refreshToken(), IP_A)
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andExpect(LogoutIntegrationTest::assertNoRefreshCookie)
            .andReturn();

    long retryAfter = Long.parseLong(rejected.getResponse().getHeader(HttpHeaders.RETRY_AFTER));

    assertThat(retryAfter).isBetween(1L, 60L);

    verify(refreshTokenRepository, never()).revokeFamily(anyString(), any(Instant.class));

    assertThat(snapshot(tokens.refreshToken(), metadata.familyId())).isEqualTo(before);

    assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken())).isEqualTo(metadata);

    // 別IPからは正常なログアウトが可能である。
    assertLogoutSuccess(performLogout(tokens.refreshToken(), IP_B));

    assertFamilyRevoked(metadata);
  }

  @Test
  @Timeout(60)
  @DisplayName("RefreshとLogoutの同時実行後は対象FamilyのTokenを利用できない")
  void revokesFamilyAfterConcurrentRefreshAndLogout() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens initial = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata =
        refreshTokenService.verifyRefreshToken(initial.refreshToken());

    Set<String> tokenKeysBefore = keys(TOKEN_PREFIX);

    Set<String> familyKeysBefore = keys(FAMILY_PREFIX);

    MockHttpServletRequestBuilder refreshRequest =
        requestWithCsrf(REFRESH_URL, initial.refreshToken(), IP_A);

    MockHttpServletRequestBuilder logoutRequest =
        requestWithCsrf(LOGOUT_URL, initial.refreshToken(), IP_B);

    CountDownLatch ready = new CountDownLatch(2);

    CountDownLatch start = new CountDownLatch(1);

    var executor = Executors.newFixedThreadPool(2);

    try {

      var refreshFuture =
          executor.submit(
              () -> {
                awaitConcurrentStart(ready, start);

                return mockMvc.perform(refreshRequest).andReturn();
              });

      var logoutFuture =
          executor.submit(
              () -> {
                awaitConcurrentStart(ready, start);

                return mockMvc.perform(logoutRequest).andReturn();
              });

      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      MvcResult refreshResult = refreshFuture.get(30, TimeUnit.SECONDS);

      MvcResult logoutResult = logoutFuture.get(30, TimeUnit.SECONDS);

      assertLogoutResponse(logoutResult);

      assertThat(refreshResult.getResponse().getStatus()).isIn(200, 401);

      assertFamilyRevoked(metadata);

      assertInvalidStoredToken(initial.refreshToken());

      assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyKeysBefore);

      Set<String> expectedTokenKeys = new HashSet<>(tokenKeysBefore);

      if (refreshResult.getResponse().getStatus() == 200) {

        // Rotationが先に成功してもLogoutで新Tokenを含むFamilyを失効する。
        SessionTokens rotated = extractTokens(refreshResult);

        assertThat(rotated.refreshToken()).isNotEqualTo(initial.refreshToken());

        expectedTokenKeys.add(tokenKey(rotated.refreshToken()));

        assertInvalidStoredToken(rotated.refreshToken());

        assertInvalidRefresh(performRefresh(rotated.refreshToken(), IP_A));

        assertAbsoluteExpiration(tokenKey(rotated.refreshToken()), metadata.expiresAt());

      } else {

        // Logoutが先に完了した場合はRefreshを拒否する。
        assertInvalidRefreshResponse(refreshResult);
      }

      assertThat(keys(TOKEN_PREFIX)).isEqualTo(expectedTokenKeys);

      assertInvalidRefresh(performRefresh(initial.refreshToken(), IP_A));

      assertAbsoluteExpiration(tokenKey(initial.refreshToken()), metadata.expiresAt());

      assertAbsoluteExpiration(familyKey(metadata.familyId()), metadata.expiresAt());

    } finally {

      start.countDown();

      executor.shutdownNow();

      assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  @DisplayName("既存DBトランザクション内ではLogoutを実行しない")
  void rejectsLogoutInsideExistingTransaction() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    FamilySnapshot before = snapshot(tokens.refreshToken(), metadata.familyId());

    MockHttpServletRequest request = new MockHttpServletRequest("POST", LOGOUT_URL);

    request.setCookies(new Cookie(REFRESH_COOKIE, tokens.refreshToken()));

    TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transactionTemplate.executeWithoutResult(
                    transaction -> logoutService.logout(request)))
        .isInstanceOf(IllegalTransactionStateException.class);

    verify(refreshTokenRepository, never()).revokeFamily(anyString(), any(Instant.class));

    assertThat(snapshot(tokens.refreshToken(), metadata.familyId())).isEqualTo(before);

    assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken())).isEqualTo(metadata);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("Family失効処理の障害時はCookieを維持し内部再試行を行わない")
  void failsClosedWhenFamilyRevocationFails(boolean infrastructureFailure) throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    FamilySnapshot before = snapshot(tokens.refreshToken(), metadata.familyId());

    Set<String> tokenKeysBefore = keys(TOKEN_PREFIX);

    Set<String> familyKeysBefore = keys(FAMILY_PREFIX);

    String sensitiveMarker = "SENSITIVE-LOGOUT-TEST-DETAIL";

    RuntimeException failure =
        infrastructureFailure
            ? new RedisConnectionFailureException(sensitiveMarker)
            : new IllegalStateException(sensitiveMarker);

    String tokenHash = refreshTokenHasher.hash(tokens.refreshToken());

    // 最初の失効処理だけ障害を発生させ、次回は実Redis処理へ戻す。
    doThrow(failure)
        .doCallRealMethod()
        .when(refreshTokenRepository)
        .revokeFamily(eq(tokenHash), any(Instant.class));

    int expectedStatus = infrastructureFailure ? 503 : 500;

    String expectedCode =
        infrastructureFailure
            ? "AUTH_REFRESH_TOKEN_UNAVAILABLE"
            : "AUTH_REFRESH_TOKEN_OPERATION_FAILED";

    MvcResult result =
        performLogout(tokens.refreshToken(), IP_A)
            .andExpect(status().is(expectedStatus))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value(expectedCode))
            .andExpect(LogoutIntegrationTest::assertNoRefreshCookie)
            .andReturn();

    verify(refreshTokenRepository, times(1)).revokeFamily(eq(tokenHash), any(Instant.class));

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(sensitiveMarker, tokens.refreshToken(), tokens.accessToken());

    assertThat(snapshot(tokens.refreshToken(), metadata.familyId())).isEqualTo(before);

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(tokenKeysBefore);

    assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyKeysBefore);

    assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken())).isEqualTo(metadata);

    // クライアントが明示的に再実行した場合は正常に失効できる。
    assertLogoutSuccess(performLogout(tokens.refreshToken(), IP_A));

    verify(refreshTokenRepository, times(2)).revokeFamily(eq(tokenHash), any(Instant.class));

    assertFamilyRevoked(metadata);

    assertInvalidStoredToken(tokens.refreshToken());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  @DisplayName("TENANT FamilyをACTIVEまたはUSED Tokenで失効できる")
  void revokesTenantFamilyWithActiveOrUsedToken(boolean useOldToken) throws Exception {

    TestUser user = createActiveUser();

    // 所属状態に依存せずLogoutできることを確認する。
    // 会社選択API実装前のテスト専用Context。
    TenantContext tenantContext = TenantContext.tenant(Long.MAX_VALUE);

    SessionTokens independent = login(user, IP_B);

    VerifiedRefreshTokenV3 independentMetadata =
        refreshTokenService.verifyRefreshToken(independent.refreshToken());

    String initialToken = issueTenantLogoutFixture(user, tenantContext);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(initialToken);

    assertThat(metadata.familyId()).isNotEqualTo(independentMetadata.familyId());

    // Logoutのテスト用にRepository経由のRotationを行う。
    // Refresh APIの所属検証とは独立したFixture準備。
    var rotated = refreshTokenService.rotateRefreshToken(initialToken);

    String currentToken = rotated.refreshToken().tokenValue();

    VerifiedRefreshTokenV3 currentMetadata = refreshTokenService.verifyRefreshToken(currentToken);

    assertThat(currentMetadata.familyId()).isEqualTo(metadata.familyId());

    assertThat(currentMetadata.tenantContext()).isEqualTo(tenantContext);

    assertThat(currentMetadata.expiresAt()).isEqualTo(metadata.expiresAt());

    FamilySnapshot oldBefore = snapshot(initialToken, metadata.familyId());

    FamilySnapshot currentBefore = snapshot(currentToken, metadata.familyId());

    FamilySnapshot independentBefore =
        snapshot(independent.refreshToken(), independentMetadata.familyId());

    assertThat(oldBefore.tokenRecord()).contains("|USED|");

    assertThat(currentBefore.tokenRecord()).contains("|ACTIVE|");

    Set<String> tokenKeysBefore = keys(TOKEN_PREFIX);

    Set<String> familyKeysBefore = keys(FAMILY_PREFIX);

    String logoutToken = useOldToken ? initialToken : currentToken;

    assertLogoutSuccess(performLogout(logoutToken, IP_A));

    assertFamilyRevoked(metadata);

    FamilySnapshot oldAfter = snapshot(initialToken, metadata.familyId());

    FamilySnapshot currentAfter = snapshot(currentToken, metadata.familyId());

    assertThat(oldAfter.tokenRecord()).isEqualTo(oldBefore.tokenRecord());

    assertThat(currentAfter.tokenRecord()).isEqualTo(currentBefore.tokenRecord());

    assertThat(currentAfter.familyRecord())
        .isEqualTo(currentBefore.familyRecord().replace("|ACTIVE|", "|REVOKED|"))
        .endsWith("|TENANT|" + Long.MAX_VALUE);

    assertThat(oldAfter.tokenExpiresAt()).isEqualTo(oldBefore.tokenExpiresAt());

    assertThat(currentAfter.tokenExpiresAt()).isEqualTo(currentBefore.tokenExpiresAt());

    assertThat(currentAfter.familyExpiresAt()).isEqualTo(currentBefore.familyExpiresAt());

    assertInvalidStoredToken(initialToken);

    assertInvalidStoredToken(currentToken);

    assertInvalidRefresh(performRefresh(initialToken, IP_A));

    assertInvalidRefresh(performRefresh(currentToken, IP_A));

    // 再度Logoutしても正常終了する。
    assertLogoutSuccess(performLogout(currentToken, IP_A));

    assertThat(snapshot(currentToken, metadata.familyId())).isEqualTo(currentAfter);

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(tokenKeysBefore);

    assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyKeysBefore);

    // 同一会員の独立したACCOUNT Familyは維持する。
    assertThat(snapshot(independent.refreshToken(), independentMetadata.familyId()))
        .isEqualTo(independentBefore);

    assertThat(refreshTokenService.verifyRefreshToken(independent.refreshToken()))
        .isEqualTo(independentMetadata);

    SessionTokens nextAccount = refresh(independent.refreshToken(), IP_B);

    assertThat(refreshTokenService.verifyRefreshToken(nextAccount.refreshToken()).familyId())
        .isEqualTo(independentMetadata.familyId());

    assertMe(user, nextAccount.accessToken());
  }

  @Test
  @DisplayName("旧v2 Tokenは更新せずLogoutでも旧Keyを変更しない")
  void rejectsLegacyV2RefreshWithoutMutatingOldKeys() throws Exception {

    TestUser user = createActiveUser();

    // 旧Repositoryは既存セッションのFixture作成にのみ使用する。
    RefreshTokenV2Repository legacyRepository = new RefreshTokenV2Repository(redisTemplate);

    String rawToken = refreshTokenGenerator.generate();

    String hash = refreshTokenHasher.hash(rawToken);

    UUID familyId = UUID.randomUUID();

    Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    Instant expiresAt = issuedAt.plusSeconds(3600);

    RefreshTokenFamilyMetadata family =
        new RefreshTokenFamilyMetadata(
            user.id(), familyId, RefreshTokenFamilyStatus.ACTIVE, hash, issuedAt, expiresAt);

    RefreshTokenRecord token =
        new RefreshTokenRecord(familyId, RefreshTokenState.ACTIVE, issuedAt, expiresAt);

    String legacyTokenKey = "auth:refresh-token:v2:" + hash;

    String legacyFamilyKey = "auth:refresh-family:v2:" + familyId;

    assertThat(legacyRepository.saveInitial(family, token))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);

    try {

      var originalLegacy = legacyRepository.findActive(hash, Instant.now());

      assertThat(originalLegacy).isPresent();

      String tokenBefore = redisTemplate.opsForValue().get(legacyTokenKey);

      String familyBefore = redisTemplate.opsForValue().get(legacyFamilyKey);

      assertThat(tokenBefore).isNotNull();

      assertThat(familyBefore).isNotNull();

      assertAbsoluteExpiration(legacyTokenKey, expiresAt);

      assertAbsoluteExpiration(legacyFamilyKey, expiresAt);

      SessionTokens independent = login(user, IP_B);

      VerifiedRefreshTokenV3 independentMetadata =
          refreshTokenService.verifyRefreshToken(independent.refreshToken());

      Set<String> v3TokenKeys = keys(TOKEN_PREFIX);

      Set<String> v3FamilyKeys = keys(FAMILY_PREFIX);

      // 旧v2 Tokenは新サービスでは認証できない。
      assertInvalidStoredToken(rawToken);

      assertInvalidRefresh(performRefresh(rawToken, IP_A));

      // 存在しないv3 TokenとしてCookieのみ削除する。
      assertLogoutSuccess(performLogout(rawToken, IP_A));

      assertInvalidRefresh(performRefresh(rawToken, IP_A));

      assertThat(redisTemplate.opsForValue().get(legacyTokenKey)).isEqualTo(tokenBefore);

      assertThat(redisTemplate.opsForValue().get(legacyFamilyKey)).isEqualTo(familyBefore);

      assertAbsoluteExpiration(legacyTokenKey, expiresAt);

      assertAbsoluteExpiration(legacyFamilyKey, expiresAt);

      assertThat(legacyRepository.findActive(hash, Instant.now())).isEqualTo(originalLegacy);

      // v3への暗黙的な移行・発行・失効を行わない。
      assertThat(keys(TOKEN_PREFIX)).isEqualTo(v3TokenKeys);

      assertThat(keys(FAMILY_PREFIX)).isEqualTo(v3FamilyKeys);

      assertThat(refreshTokenService.verifyRefreshToken(independent.refreshToken()))
          .isEqualTo(independentMetadata);

    } finally {

      // テスト自身が生成したv2 Keyのみ削除する。
      redisTemplate.delete(List.of(legacyTokenKey, legacyFamilyKey));
    }
  }

  private String issueTenantLogoutFixture(TestUser user, TenantContext tenantContext) {

    String rawToken = refreshTokenGenerator.generate();

    String hash = refreshTokenHasher.hash(rawToken);

    UUID familyId = UUID.randomUUID();

    Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    Instant expiresAt = issuedAt.plusSeconds(3600);

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            user.id(),
            familyId,
            RefreshTokenFamilyStatus.ACTIVE,
            hash,
            issuedAt,
            expiresAt,
            tenantContext);

    RefreshTokenRecord token =
        new RefreshTokenRecord(familyId, RefreshTokenState.ACTIVE, issuedAt, expiresAt);

    assertThat(refreshTokenRepository.saveInitial(family, token))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);

    VerifiedRefreshTokenV3 verified = refreshTokenService.verifyRefreshToken(rawToken);

    assertThat(verified.userId()).isEqualTo(user.id());

    assertThat(verified.familyId()).isEqualTo(familyId);

    assertThat(verified.tenantContext()).isEqualTo(tenantContext);

    assertThat(verified.expiresAt()).isEqualTo(expiresAt);

    return rawToken;
  }

  private TestUser createActiveUser() {

    String email = "logout-integration-" + UUID.randomUUID() + "@example.com";

    fixtureEmails.add(email);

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
        VALUES (?, ?, 'ACTIVE', ?,
                CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
        email,
        DISPLAY_NAME,
        Timestamp.from(Instant.now()));

    Long userId =
        jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);

    assertThat(userId).isNotNull().isPositive();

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

    return new TestUser(userId, email);
  }

  private SessionTokens login(TestUser user, String ip) throws Exception {

    String body =
        """
        {
          "email": "%s",
          "password": "%s"
        }
        """
            .formatted(user.email(), RAW_PASSWORD);

    MvcResult result =
        mockMvc
            .perform(
                requestWithCsrf(LOGIN_URL, null, ip)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user.userId").value(user.id()))
            .andReturn();

    return extractTokens(result);
  }

  private SessionTokens refresh(String tokenValue, String ip) throws Exception {

    MvcResult result =
        performRefresh(tokenValue, ip)
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andReturn();

    return extractTokens(result);
  }

  private ResultActions performRefresh(String tokenValue, String ip) throws Exception {

    return mockMvc.perform(requestWithCsrf(REFRESH_URL, tokenValue, ip));
  }

  private ResultActions performLogout(String tokenValue, String ip) throws Exception {

    return mockMvc.perform(requestWithCsrf(LOGOUT_URL, tokenValue, ip));
  }

  private MockHttpServletRequestBuilder requestWithCsrf(String url, String refreshToken, String ip)
      throws Exception {

    CsrfPair csrf = issueCsrf();

    MockHttpServletRequestBuilder request =
        postAt(url, ip).cookie(csrf.cookie()).header(CSRF_HEADER, csrf.token());

    if (refreshToken != null) {

      request.cookie(new Cookie(REFRESH_COOKIE, refreshToken));
    }

    return request;
  }

  private static MockHttpServletRequestBuilder postAt(String url, String ip) {

    return post(url)
        .with(
            request -> {
              request.setRemoteAddr(ip);

              return request;
            });
  }

  private CsrfPair issueCsrf() throws Exception {

    MvcResult result =
        mockMvc
            .perform(get(CSRF_URL))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.headerName").value(CSRF_HEADER))
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();

    Cookie cookie = result.getResponse().getCookie(CSRF_COOKIE);

    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");

    assertThat(cookie).isNotNull();

    assertThat(token).isNotBlank();

    return new CsrfPair(cookie, token);
  }

  private SessionTokens extractTokens(MvcResult result) throws Exception {

    String body = result.getResponse().getContentAsString();

    String accessToken = JsonPath.read(body, "$.accessToken");

    List<String> cookieHeaders =
        result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
            .filter(value -> value.startsWith(REFRESH_COOKIE + "="))
            .toList();

    assertThat(cookieHeaders).hasSize(1);

    String[] attributes = cookieHeaders.getFirst().split(";\\s*");

    String refreshToken = attributes[0].substring((REFRESH_COOKIE + "=").length());

    assertThat(attributes)
        .contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/api/auth")
        .noneMatch(attribute -> attribute.startsWith("Domain="));

    assertThat(RefreshTokenGenerator.isValidToken(refreshToken)).isTrue();

    assertThat(accessToken.split("\\.")).hasSize(3);

    assertThat(body).doesNotContain(refreshToken);

    return new SessionTokens(accessToken, refreshToken);
  }

  private static void assertLogoutSuccess(ResultActions actions) throws Exception {

    assertLogoutResponse(actions.andReturn());
  }

  private static void assertLogoutResponse(MvcResult result) throws Exception {

    status().isNoContent().match(result);

    content().string("").match(result);

    header().string(HttpHeaders.CACHE_CONTROL, "no-store").match(result);

    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .filteredOn(value -> value.startsWith(REFRESH_COOKIE + "="))
        .singleElement()
        .satisfies(
            value -> {
              assertThat(value.split(";\\s*"))
                  .contains(
                      REFRESH_COOKIE + "=",
                      "Path=/api/auth",
                      "Max-Age=0",
                      "Secure",
                      "HttpOnly",
                      "SameSite=Lax")
                  .noneMatch(attribute -> attribute.startsWith("Domain="));

              assertThat(value).contains("; Expires=");
            });

    assertThat(result.getRequest().getSession(false)).isNull();
  }

  private static void assertNoRefreshCookie(MvcResult result) throws Exception {

    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .noneMatch(value -> value.startsWith(REFRESH_COOKIE + "="));

    jsonPath("$.accessToken").doesNotHaveJsonPath().match(result);

    jsonPath("$.refreshToken").doesNotHaveJsonPath().match(result);
  }

  private static void assertInvalidRefresh(ResultActions actions) throws Exception {

    assertInvalidRefreshResponse(actions.andReturn());
  }

  private static void assertInvalidRefreshResponse(MvcResult result) throws Exception {

    status().isUnauthorized().match(result);

    jsonPath("$.code").value("AUTH_REFRESH_TOKEN_INVALID").match(result);

    assertNoRefreshCookie(result);
  }

  private void assertInvalidStoredToken(String tokenValue) {

    assertThatThrownBy(() -> refreshTokenService.verifyRefreshToken(tokenValue))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));
  }

  private void assertMe(TestUser user, String accessToken) throws Exception {

    mockMvc
        .perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(user.id()))
        .andExpect(jsonPath("$.email").value(user.email()))
        .andExpect(jsonPath("$.status").value("ACTIVE"));
  }

  private void assertFamilyRevoked(VerifiedRefreshTokenV3 metadata) {

    String familyKey = familyKey(metadata.familyId());

    assertThat(redisTemplate.opsForValue().get(familyKey)).contains("|REVOKED|");

    assertAbsoluteExpiration(familyKey, metadata.expiresAt());
  }

  private FamilySnapshot snapshot(String tokenValue, UUID familyId) {

    String tokenKey = tokenKey(tokenValue);

    String familyKey = familyKey(familyId);

    String tokenRecord = redisTemplate.opsForValue().get(tokenKey);

    String familyRecord = redisTemplate.opsForValue().get(familyKey);

    assertThat(tokenRecord).isNotNull();

    assertThat(familyRecord).isNotNull();

    return new FamilySnapshot(
        tokenRecord, familyRecord, absoluteExpiration(tokenKey), absoluteExpiration(familyKey));
  }

  private void assertNoRawTokenStored(String tokenValue, UUID familyId) {

    assertThat(redisTemplate.hasKey(TOKEN_PREFIX + tokenValue)).isFalse();

    assertThat(redisTemplate.opsForValue().get(tokenKey(tokenValue)))
        .isNotNull()
        .doesNotContain(tokenValue);

    assertThat(redisTemplate.opsForValue().get(familyKey(familyId)))
        .isNotNull()
        .doesNotContain(tokenValue);
  }

  private long absoluteExpiration(String key) {

    Long expiration = redisTemplate.execute(EXPIRATION_SCRIPT, List.of(key));

    assertThat(expiration).isNotNull().isPositive();

    return expiration;
  }

  private void assertAbsoluteExpiration(String key, Instant expectedExpiration) {

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();

    assertThat(absoluteExpiration(key)).isEqualTo(expectedExpiration.toEpochMilli());
  }

  private String tokenKey(String tokenValue) {

    return TOKEN_PREFIX + refreshTokenHasher.hash(tokenValue);
  }

  private static String familyKey(UUID familyId) {

    return FAMILY_PREFIX + familyId;
  }

  private Set<String> keys(String prefix) {

    Set<String> result = redisTemplate.keys(prefix + "*");

    return result == null ? new HashSet<>() : new HashSet<>(result);
  }

  private Set<String> newKeys(String prefix, Set<String> originalKeys) {

    Set<String> result = keys(prefix);

    result.removeAll(originalKeys);

    return result;
  }

  private void deleteNewKeys(String prefix, Set<String> originalKeys) {

    if (originalKeys == null) {

      return;
    }

    Set<String> created = newKeys(prefix, originalKeys);

    if (!created.isEmpty()) {

      redisTemplate.delete(created);
    }
  }

  private static void awaitConcurrentStart(CountDownLatch ready, CountDownLatch start)
      throws InterruptedException {

    ready.countDown();

    if (!start.await(10, TimeUnit.SECONDS)) {

      throw new IllegalStateException("Concurrent Logout start timed out.");
    }
  }

  private record TestUser(Long id, String email) {}

  private record CsrfPair(Cookie cookie, String token) {

    @Override
    public String toString() {

      return "CsrfPair[REDACTED]";
    }
  }

  private record SessionTokens(String accessToken, String refreshToken) {

    @Override
    public String toString() {

      return "SessionTokens[REDACTED]";
    }
  }

  private record FamilySnapshot(
      String tokenRecord, String familyRecord, long tokenExpiresAt, long familyExpiresAt) {}
}
