package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitIdentifierHasher;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import com.sisa.domain.auth.repository.RefreshTokenInitialSaveStatus;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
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
import java.time.Duration;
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
      "app.auth.rate-limit.refresh.ip.max-requests=8",
      "app.auth.rate-limit.refresh.ip.window=1m"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DisplayName("Refresh Token更新API・MySQL・Redis統合テスト")
class RefreshIntegrationTest {

  private static final String CSRF_URL = "/api/auth/csrf";

  private static final String LOGIN_URL = "/api/auth/login";

  private static final String REFRESH_URL = "/api/auth/refresh";

  private static final String ME_URL = "/api/auth/me";

  private static final String CSRF_COOKIE = "XSRF-TOKEN";

  private static final String CSRF_HEADER = "X-XSRF-TOKEN";

  private static final String REFRESH_COOKIE = "refresh_token";

  private static final String RAW_PASSWORD = "TestPassword123!";

  private static final String DISPLAY_NAME = "更新テストユーザー";

  private static final String IP_A = "192.0.2.151";

  private static final String IP_B = "192.0.2.152";

  private static final String TOKEN_PREFIX = "auth:refresh-token:v3:";

  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";

  private static final String RATE_LIMIT_PREFIX = "auth:rate-limit:";

  private static final long REFRESH_TTL_SECONDS = 604800L;

  private static final long ACCESS_TTL_SECONDS = 900L;

  private static final DefaultRedisScript<Long> EXPIRATION_SCRIPT =
      new DefaultRedisScript<>("return redis.call('PEXPIRETIME', KEYS[1])", Long.class);

  private final Set<String> fixtureEmails = new HashSet<>();

  private final Set<Long> fixtureTenantIds = new HashSet<>();

  private Set<String> originalTokenKeys;

  private Set<String> originalFamilyKeys;

  private Set<String> originalRateLimitKeys;

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired private PasswordEncoder passwordEncoder;

  @Autowired private JwtTokenProvider jwtTokenProvider;

  @Autowired private RefreshService refreshService;

  @Autowired private RefreshTokenService refreshTokenService;

  @Autowired private RefreshTokenGenerator refreshTokenGenerator;

  @Autowired private RefreshTokenHasher refreshTokenHasher;

  @Autowired private RateLimitIdentifierHasher identifierHasher;

  @Autowired private PlatformTransactionManager transactionManager;

  @MockitoSpyBean private RefreshTokenV3Repository refreshTokenRepository;

  @MockitoSpyBean private RefreshTokenCookieFactory refreshTokenCookieFactory;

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

      // 外部キー制約に従い会社所属を先に削除する。
      for (Long tenantId : fixtureTenantIds) {

        jdbcTemplate.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenantId);

        jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenantId);
      }

      fixtureTenantIds.clear();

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
  @DisplayName("ログインから連続更新および会員情報取得まで正常に完了する")
  void completesLoginAndConsecutiveRefreshes() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens initial = login(user, IP_A);

    VerifiedRefreshTokenV3 original =
        refreshTokenService.verifyRefreshToken(initial.refreshToken());

    SessionTokens first = refresh(user, initial.refreshToken(), IP_A);

    VerifiedRefreshTokenV3 firstMetadata =
        refreshTokenService.verifyRefreshToken(first.refreshToken());

    assertRotation(initial, first, original, firstMetadata);

    assertMe(user, first.accessToken());

    SessionTokens second = refresh(user, first.refreshToken(), IP_A);

    VerifiedRefreshTokenV3 secondMetadata =
        refreshTokenService.verifyRefreshToken(second.refreshToken());

    assertRotation(first, second, firstMetadata, secondMetadata);

    assertMe(user, second.accessToken());

    assertThat(secondMetadata.familyId()).isEqualTo(original.familyId());

    assertThat(secondMetadata.expiresAt()).isEqualTo(original.expiresAt());

    assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).hasSize(3);

    assertThat(newKeys(FAMILY_PREFIX, originalFamilyKeys)).hasSize(1);

    assertThat(redisTemplate.opsForValue().get(tokenKey(initial.refreshToken())))
        .contains("|USED|");

    assertThat(redisTemplate.opsForValue().get(tokenKey(first.refreshToken()))).contains("|USED|");

    assertThat(redisTemplate.opsForValue().get(tokenKey(second.refreshToken())))
        .contains("|ACTIVE|");

    assertNoRawTokenStored(initial.refreshToken(), original.familyId());

    assertNoRawTokenStored(first.refreshToken(), original.familyId());

    assertNoRawTokenStored(second.refreshToken(), original.familyId());
  }

  @Test
  @DisplayName("旧Tokenの再利用で対象Familyのみ失効する")
  void revokesOnlyCompromisedFamilyOnReuse() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens initial = login(user, IP_A);

    SessionTokens independent = login(user, IP_B);

    VerifiedRefreshTokenV3 original =
        refreshTokenService.verifyRefreshToken(initial.refreshToken());

    VerifiedRefreshTokenV3 independentMetadata =
        refreshTokenService.verifyRefreshToken(independent.refreshToken());

    SessionTokens rotated = refresh(user, initial.refreshToken(), IP_A);

    assertThat(original.familyId()).isNotEqualTo(independentMetadata.familyId());

    Set<String> tokensBeforeReuse = keys(TOKEN_PREFIX);

    assertInvalidRefresh(performRefresh(initial.refreshToken(), IP_A));

    assertFamilyRevoked(original.familyId());

    assertInvalidRefresh(performRefresh(rotated.refreshToken(), IP_A));

    assertInvalidStoredToken(rotated.refreshToken());

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(tokensBeforeReuse);

    assertThat(refreshTokenService.verifyRefreshToken(independent.refreshToken()))
        .isEqualTo(independentMetadata);

    SessionTokens independentNext = refresh(user, independent.refreshToken(), IP_B);

    assertMe(user, independentNext.accessToken());
  }

  @Test
  @DisplayName("ログイン後に停止された会員の更新を拒否しFamilyを失効する")
  void revokesFamilyWhenUserBecomesSuspended() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    assertThat(jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", user.id()))
        .isEqualTo(1);

    assertInvalidRefresh(performRefresh(tokens.refreshToken(), IP_A));

    assertFamilyRevoked(metadata.familyId());

    assertInvalidStoredToken(tokens.refreshToken());

    assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).hasSize(2);

    mockMvc
        .perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_ACCESS_TOKEN_INVALID"));
  }

  @Test
  @DisplayName("Redis上で有効期限が終了したTokenの更新を拒否する")
  void rejectsExpiredRedisToken() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    String key = tokenKey(tokens.refreshToken());

    String familyKey = familyKey(metadata.familyId());

    assertThat(redisTemplate.expireAt(key, Date.from(Instant.EPOCH))).isTrue();

    assertThat(redisTemplate.expireAt(familyKey, Date.from(Instant.EPOCH))).isTrue();

    assertThat(redisTemplate.hasKey(key)).isFalse();

    assertThat(redisTemplate.hasKey(familyKey)).isFalse();

    assertInvalidRefresh(performRefresh(tokens.refreshToken(), IP_A));

    assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).isEmpty();

    assertThat(newKeys(FAMILY_PREFIX, originalFamilyKeys)).isEmpty();
  }

  @Test
  @Timeout(60)
  @DisplayName("同一Tokenの同時更新では一度のみ成功し再利用を検知する")
  void detectsConcurrentRefreshTokenReuse() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens initial = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata =
        refreshTokenService.verifyRefreshToken(initial.refreshToken());

    CsrfPair firstCsrf = issueCsrf();

    CsrfPair secondCsrf = issueCsrf();

    var executor = Executors.newFixedThreadPool(2);

    CountDownLatch ready = new CountDownLatch(2);

    CountDownLatch start = new CountDownLatch(1);

    try {

      var first =
          executor.submit(
              () -> {
                awaitConcurrentStart(ready, start);

                return mockMvc
                    .perform(
                        refreshRequest(initial.refreshToken(), IP_A)
                            .cookie(firstCsrf.cookie())
                            .header(CSRF_HEADER, firstCsrf.token()))
                    .andReturn();
              });

      var second =
          executor.submit(
              () -> {
                awaitConcurrentStart(ready, start);

                return mockMvc
                    .perform(
                        refreshRequest(initial.refreshToken(), IP_B)
                            .cookie(secondCsrf.cookie())
                            .header(CSRF_HEADER, secondCsrf.token()))
                    .andReturn();
              });

      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      List<MvcResult> results =
          List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

      assertThat(results)
          .extracting(result -> result.getResponse().getStatus())
          .containsExactlyInAnyOrder(200, 401);

      for (MvcResult result : results) {

        if (result.getResponse().getStatus() == 200) {

          SessionTokens issued = extractTokens(result);

          assertInvalidStoredToken(issued.refreshToken());

        } else {

          jsonPath("$.code").value("AUTH_REFRESH_TOKEN_INVALID").match(result);

          assertNoTokens(result);
        }
      }

      assertFamilyRevoked(metadata.familyId());

      assertInvalidStoredToken(initial.refreshToken());

      assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).hasSize(2);

      assertThat(newKeys(FAMILY_PREFIX, originalFamilyKeys)).hasSize(1);

    } finally {

      start.countDown();

      executor.shutdownNow();

      assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  @DisplayName("CSRF検証失敗時にはRedisのTokenを変更しない")
  void preservesSessionWhenCsrfIsInvalid() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    String key = tokenKey(tokens.refreshToken());

    String familyKey = familyKey(metadata.familyId());

    String originalToken = redisTemplate.opsForValue().get(key);

    String originalFamily = redisTemplate.opsForValue().get(familyKey);

    Set<String> originalKeys = keys(TOKEN_PREFIX);

    mockMvc
        .perform(refreshRequest(tokens.refreshToken(), IP_A))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(RefreshIntegrationTest::assertNoTokens);

    assertThat(redisTemplate.opsForValue().get(key)).isEqualTo(originalToken);

    assertThat(redisTemplate.opsForValue().get(familyKey)).isEqualTo(originalFamily);

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(originalKeys);

    assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken())).isEqualTo(metadata);

    assertAbsoluteExpiration(key, metadata.expiresAt());

    assertAbsoluteExpiration(familyKey, metadata.expiresAt());
  }

  @Test
  @DisplayName("Refresh IP制限超過時にはRotationを実行しない")
  void preventsRotationWhenIpRateLimitIsExceeded() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens initial = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata =
        refreshTokenService.verifyRefreshToken(initial.refreshToken());

    String invalidToken = refreshTokenGenerator.generate();

    assertThat(redisTemplate.hasKey(tokenKey(invalidToken))).isFalse();

    for (int index = 0; index < 8; index++) {

      assertInvalidRefresh(performRefresh(invalidToken, IP_A));
    }

    Set<String> keysBeforeRejection = keys(TOKEN_PREFIX);

    MvcResult rejected =
        performRefresh(initial.refreshToken(), IP_A)
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andExpect(RefreshIntegrationTest::assertNoTokens)
            .andReturn();

    long retryAfter = Long.parseLong(rejected.getResponse().getHeader(HttpHeaders.RETRY_AFTER));

    assertThat(retryAfter).isBetween(1L, 60L);

    String ipKey = rateLimitKey(AuthRateLimitEndpoint.REFRESH, RateLimitScope.IP, IP_A);

    assertThat(redisTemplate.opsForValue().get(ipKey)).isEqualTo("8");

    assertThat(
            keys(
                RATE_LIMIT_PREFIX
                    + RateLimitScope.EMAIL.getKey()
                    + ":"
                    + AuthRateLimitEndpoint.REFRESH.getKey()
                    + ":"))
        .isEmpty();

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(keysBeforeRejection);

    assertThat(refreshTokenService.verifyRefreshToken(initial.refreshToken())).isEqualTo(metadata);

    SessionTokens rotated = refresh(user, initial.refreshToken(), IP_B);

    assertMe(user, rotated.accessToken());
  }

  @Test
  @DisplayName("Rotation後のCookie生成失敗時にFamilyを失効する")
  void revokesFamilyWhenCookieCreationFails() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens initial = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata =
        refreshTokenService.verifyRefreshToken(initial.refreshToken());

    String sensitiveMarker = "SENSITIVE-REFRESH-TEST-DETAIL";

    doThrow(new IllegalStateException(sensitiveMarker))
        .when(refreshTokenCookieFactory)
        .create(any());

    MvcResult result =
        performRefresh(initial.refreshToken(), IP_A)
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("AUTH_REFRESH_TOKEN_OPERATION_FAILED"))
            .andExpect(RefreshIntegrationTest::assertNoTokens)
            .andReturn();

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(sensitiveMarker, initial.refreshToken());

    assertFamilyRevoked(metadata.familyId());

    assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).hasSize(2);

    assertInvalidStoredToken(initial.refreshToken());
  }

  @Test
  @DisplayName("既存DBトランザクション内ではRefreshを実行しない")
  void rejectsRefreshInsideExistingTransaction() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transactionTemplate.executeWithoutResult(
                    transaction -> refreshService.refresh(tokens.refreshToken())))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken())).isEqualTo(metadata);

    assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).hasSize(1);
  }

  @Test
  @DisplayName("RotationのRedis通信障害時は再試行せず503を返す")
  void failsClosedWhenRotationRepositoryIsUnavailable() throws Exception {

    TestUser user = createActiveUser();

    SessionTokens tokens = login(user, IP_A);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(tokens.refreshToken());

    doThrow(new RedisConnectionFailureException("Test Redis failure"))
        .when(refreshTokenRepository)
        .rotate(anyString(), anyString(), any(Instant.class));

    performRefresh(tokens.refreshToken(), IP_A)
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("AUTH_REFRESH_TOKEN_UNAVAILABLE"))
        .andExpect(RefreshIntegrationTest::assertNoTokens);

    verify(refreshTokenRepository, times(1)).rotate(anyString(), anyString(), any(Instant.class));

    assertThat(refreshTokenService.verifyRefreshToken(tokens.refreshToken())).isEqualTo(metadata);

    assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).hasSize(1);

    assertThat(newKeys(FAMILY_PREFIX, originalFamilyKeys)).hasSize(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"HQ_ADMIN", "MEMBER"})
  @DisplayName("有効な会社所属のTENANT認証コンテキストを維持する")
  void refreshesActiveTenantMembership(String role) throws Exception {

    TestUser user = createActiveUser();

    Long tenantId = createTenant();

    createTenantMembership(user.id(), tenantId, role);

    String initialToken = issueTenantRefreshToken(user, tenantId);

    VerifiedRefreshTokenV3 original = refreshTokenService.verifyRefreshToken(initialToken);

    SessionTokens first = refreshTenant(user, tenantId, initialToken, IP_A);

    VerifiedRefreshTokenV3 firstMetadata =
        refreshTokenService.verifyRefreshToken(first.refreshToken());

    assertTenantRotation(initialToken, first, original, firstMetadata);

    SessionTokens second = refreshTenant(user, tenantId, first.refreshToken(), IP_A);

    VerifiedRefreshTokenV3 secondMetadata =
        refreshTokenService.verifyRefreshToken(second.refreshToken());

    assertTenantRotation(first.refreshToken(), second, firstMetadata, secondMetadata);

    assertThat(secondMetadata.familyId()).isEqualTo(original.familyId());

    assertThat(secondMetadata.expiresAt()).isEqualTo(original.expiresAt());

    assertThat(jwtTokenProvider.verifyAccessToken(first.accessToken()).tokenId())
        .isNotEqualTo(jwtTokenProvider.verifyAccessToken(second.accessToken()).tokenId());

    assertThat(newKeys(TOKEN_PREFIX, originalTokenKeys)).hasSize(3);

    assertThat(newKeys(FAMILY_PREFIX, originalFamilyKeys)).hasSize(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"membership-ended", "tenant-inactive", "membership-deleted"})
  @DisplayName("会社所属が無効になった場合は401を返しFamilyを失効する")
  void rejectsInvalidatedTenantMembership(String scenario) throws Exception {

    TestUser user = createActiveUser();

    Long tenantId = createTenant();

    createTenantMembership(user.id(), tenantId, "MEMBER");

    String initialToken = issueTenantRefreshToken(user, tenantId);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(initialToken);

    // 一度正常なRefreshが可能であることを確認する。
    SessionTokens active = refreshTenant(user, tenantId, initialToken, IP_A);

    switch (scenario) {
      case "membership-ended" -> endTenantMembership(user.id(), tenantId);

      case "tenant-inactive" ->
          assertThat(
                  jdbcTemplate.update(
                      """
                  UPDATE tenants
                  SET status = 'INACTIVE',
                      updated_at = CURRENT_TIMESTAMP(6)
                  WHERE id = ?
                  """,
                      tenantId))
              .isEqualTo(1);

      case "membership-deleted" ->
          assertThat(
                  jdbcTemplate.update(
                      """
                  DELETE FROM tenant_memberships
                  WHERE tenant_id = ? AND user_id = ?
                  """,
                      tenantId,
                      user.id()))
              .isEqualTo(1);

      default -> throw new IllegalArgumentException("Unknown test scenario.");
    }

    assertRejectedTenantRefresh(active.refreshToken(), metadata);
  }

  @Test
  @DisplayName("他社所属を対象会社の有効な所属として扱わない")
  void rejectsMembershipInDifferentTenant() throws Exception {

    TestUser user = createActiveUser();

    Long selectedTenantId = createTenant();

    Long otherTenantId = createTenant();

    createTenantMembership(user.id(), otherTenantId, "HQ_ADMIN");

    String initialToken = issueTenantRefreshToken(user, selectedTenantId);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(initialToken);

    assertRejectedTenantRefresh(initialToken, metadata);
  }

  @Test
  @DisplayName("TENANT Scopeでも旧Token再利用時にFamilyを失効する")
  void revokesTenantFamilyOnTokenReuse() throws Exception {

    TestUser user = createActiveUser();

    Long tenantId = createTenant();

    createTenantMembership(user.id(), tenantId, "MEMBER");

    String initialToken = issueTenantRefreshToken(user, tenantId);

    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(initialToken);

    SessionTokens rotated = refreshTenant(user, tenantId, initialToken, IP_A);

    Set<String> tokenKeysBeforeReuse = keys(TOKEN_PREFIX);

    assertInvalidRefresh(performRefresh(initialToken, IP_A));

    assertFamilyRevoked(metadata.familyId());

    assertInvalidStoredToken(rotated.refreshToken());

    assertInvalidRefresh(performRefresh(rotated.refreshToken(), IP_A));

    assertThat(keys(TOKEN_PREFIX)).isEqualTo(tokenKeysBeforeReuse);

    assertAbsoluteExpiration(familyKey(metadata.familyId()), metadata.expiresAt());
  }

  @Test
  @DisplayName("会社所属不正による失効は独立したACCOUNT Familyに影響しない")
  void isolatesAccountFamilyFromTenantMembershipFailure() throws Exception {

    TestUser user = createActiveUser();

    Long tenantId = createTenant();

    createTenantMembership(user.id(), tenantId, "MEMBER");

    SessionTokens account = login(user, IP_B);

    VerifiedRefreshTokenV3 accountMetadata =
        refreshTokenService.verifyRefreshToken(account.refreshToken());

    String tenantToken = issueTenantRefreshToken(user, tenantId);

    VerifiedRefreshTokenV3 tenantMetadata = refreshTokenService.verifyRefreshToken(tenantToken);

    assertThat(tenantMetadata.familyId()).isNotEqualTo(accountMetadata.familyId());

    endTenantMembership(user.id(), tenantId);

    assertRejectedTenantRefresh(tenantToken, tenantMetadata);

    assertThat(refreshTokenService.verifyRefreshToken(account.refreshToken()))
        .isEqualTo(accountMetadata);

    SessionTokens nextAccount = refresh(user, account.refreshToken(), IP_B);

    VerifiedRefreshTokenV3 nextMetadata =
        refreshTokenService.verifyRefreshToken(nextAccount.refreshToken());

    assertRotation(account, nextAccount, accountMetadata, nextMetadata);

    assertMe(user, nextAccount.accessToken());
  }

  // ==========================================================
  // TENANT Refresh integration fixtures.
  // ==========================================================

  private Long createTenant() {

    String name = "refresh-tenant-" + UUID.randomUUID();

    assertThat(
            jdbcTemplate.update(
                """
            INSERT INTO tenants (
                name, status, created_at, updated_at
            )
            VALUES (
                ?, 'ACTIVE',
                CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
            )
            """,
                name))
        .isEqualTo(1);

    Long tenantId =
        jdbcTemplate.queryForObject("SELECT id FROM tenants WHERE name = ?", Long.class, name);

    assertThat(tenantId).isNotNull().isPositive();

    fixtureTenantIds.add(tenantId);

    return tenantId;
  }

  private void createTenantMembership(Long userId, Long tenantId, String role) {

    assertThat(
            jdbcTemplate.update(
                """
            INSERT INTO tenant_memberships (
                tenant_id,
                user_id,
                role,
                status,
                joined_at,
                ended_at,
                created_at,
                updated_at
            )
            VALUES (
                ?, ?, ?, 'ACTIVE',
                CURRENT_TIMESTAMP(6),
                NULL,
                CURRENT_TIMESTAMP(6),
                CURRENT_TIMESTAMP(6)
            )
            """,
                tenantId,
                userId,
                role))
        .isEqualTo(1);
  }

  private void endTenantMembership(Long userId, Long tenantId) {

    assertThat(
            jdbcTemplate.update(
                """
            UPDATE tenant_memberships
            SET status = 'INACTIVE',
                ended_at = CURRENT_TIMESTAMP(6),
                updated_at = CURRENT_TIMESTAMP(6)
            WHERE tenant_id = ? AND user_id = ?
            """,
                tenantId,
                userId))
        .isEqualTo(1);
  }

  private String issueTenantRefreshToken(TestUser user, Long tenantId) {

    // 会社選択API実装前のテスト専用Fixture。
    // 実際のv3 Repositoryを利用する。
    String rawToken = refreshTokenGenerator.generate();

    String hash = refreshTokenHasher.hash(rawToken);

    UUID familyId = UUID.randomUUID();

    Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    Instant expiresAt = issuedAt.plusSeconds(3600);

    TenantContext tenantContext = TenantContext.tenant(tenantId);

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

  private SessionTokens refreshTenant(TestUser user, Long tenantId, String tokenValue, String ip)
      throws Exception {

    MvcResult result =
        performRefresh(tokenValue, ip)
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.scope").value("TENANT"))
            .andExpect(jsonPath("$.tenantId").value(tenantId.toString()))
            .andExpect(jsonPath("$.user.userId").value(user.id()))
            .andExpect(jsonPath("$.user.email").value(user.email()))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
            .andReturn();

    SessionTokens tokens = extractTokens(result, TenantContext.tenant(tenantId));

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(tokenValue, tokens.refreshToken());

    return tokens;
  }

  private void assertTenantRotation(
      String previousToken,
      SessionTokens current,
      VerifiedRefreshTokenV3 original,
      VerifiedRefreshTokenV3 updated) {

    assertThat(previousToken.equals(current.refreshToken())).isFalse();

    VerifiedAccessToken access = jwtTokenProvider.verifyAccessToken(current.accessToken());

    assertThat(access.userId()).isEqualTo(original.userId());

    assertThat(access.context().sessionId()).isEqualTo(original.familyId());

    assertThat(access.context().tenantContext())
        .isEqualTo(original.tenantContext())
        .isEqualTo(updated.tenantContext());

    assertThat(updated.userId()).isEqualTo(original.userId());

    assertThat(updated.familyId()).isEqualTo(original.familyId());

    assertThat(updated.expiresAt()).isEqualTo(original.expiresAt());

    assertThat(updated.issuedAt()).isAfterOrEqualTo(original.issuedAt());

    String oldKey = tokenKey(previousToken);

    String newKey = tokenKey(current.refreshToken());

    String familyKey = familyKey(original.familyId());

    assertThat(redisTemplate.opsForValue().get(oldKey)).contains("|USED|");

    assertThat(redisTemplate.opsForValue().get(newKey)).contains("|ACTIVE|");

    assertThat(redisTemplate.opsForValue().get(familyKey))
        .contains(
            "|ACTIVE|",
            "|" + refreshTokenHasher.hash(current.refreshToken()) + "|",
            "|TENANT|" + original.tenantContext().tenantId());

    assertAbsoluteExpiration(oldKey, original.expiresAt());

    assertAbsoluteExpiration(newKey, original.expiresAt());

    assertAbsoluteExpiration(familyKey, original.expiresAt());

    assertInvalidStoredToken(previousToken);

    assertNoRawTokenStored(current.refreshToken(), original.familyId());
  }

  private void assertRejectedTenantRefresh(String tokenValue, VerifiedRefreshTokenV3 metadata)
      throws Exception {

    assertInvalidRefresh(performRefresh(tokenValue, IP_A));

    assertFamilyRevoked(metadata.familyId());

    assertInvalidStoredToken(tokenValue);

    String key = familyKey(metadata.familyId());

    String family = redisTemplate.opsForValue().get(key);

    assertThat(family).isNotNull();

    String[] fields = family.split("\\|", -1);

    assertThat(fields).hasSize(8);

    assertThat(fields[2]).isEqualTo("REVOKED");

    assertThat(fields[6]).isEqualTo("TENANT");

    assertThat(fields[7]).isEqualTo(metadata.tenantContext().tenantId().toString());

    String currentHash = fields[3];

    // Rotation後に生成されたTokenも使用できないことを確認する。
    assertThat(currentHash).isNotEqualTo(refreshTokenHasher.hash(tokenValue));

    assertThat(refreshTokenRepository.findActive(currentHash, Instant.now())).isEmpty();

    assertAbsoluteExpiration(TOKEN_PREFIX + currentHash, metadata.expiresAt());

    assertAbsoluteExpiration(key, metadata.expiresAt());

    assertInvalidRefresh(performRefresh(tokenValue, IP_A));
  }

  private TestUser createActiveUser() {

    String email = "refresh-integration-" + UUID.randomUUID() + "@example.com";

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

    CsrfPair csrf = issueCsrf();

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
                post(LOGIN_URL)
                    .with(
                        request -> {
                          request.setRemoteAddr(ip);

                          return request;
                        })
                    .cookie(csrf.cookie())
                    .header(CSRF_HEADER, csrf.token())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user.userId").value(user.id()))
            .andReturn();

    return extractTokens(result);
  }

  private SessionTokens refresh(TestUser user, String tokenValue, String ip) throws Exception {

    MvcResult result =
        performRefresh(tokenValue, ip)
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.user.userId").value(user.id()))
            .andExpect(jsonPath("$.user.email").value(user.email()))
            .andExpect(jsonPath("$.user.displayName").value(DISPLAY_NAME))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.refreshTokenCookie").doesNotHaveJsonPath())
            .andReturn();

    SessionTokens issued = extractTokens(result);

    assertThat(result.getResponse().getContentAsString())
        .doesNotContain(tokenValue, issued.refreshToken());

    return issued;
  }

  private ResultActions performRefresh(String tokenValue, String ip) throws Exception {

    CsrfPair csrf = issueCsrf();

    return mockMvc.perform(
        refreshRequest(tokenValue, ip).cookie(csrf.cookie()).header(CSRF_HEADER, csrf.token()));
  }

  private MockHttpServletRequestBuilder refreshRequest(String tokenValue, String ip) {

    return post(REFRESH_URL)
        .with(
            request -> {
              request.setRemoteAddr(ip);

              return request;
            })
        .cookie(new Cookie(REFRESH_COOKIE, tokenValue));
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

    return extractTokens(result, TenantContext.account());
  }

  private SessionTokens extractTokens(MvcResult result, TenantContext expectedContext)
      throws Exception {

    String body = result.getResponse().getContentAsString();

    String accessToken = JsonPath.read(body, "$.accessToken");

    assertThat((String) JsonPath.read(body, "$.scope")).isEqualTo(expectedContext.scope().name());

    java.util.Map<String, Object> responseBody = JsonPath.read(body, "$");

    assertThat(responseBody)
        .containsKey("tenantId")
        .doesNotContainKeys("tenantContext", "sid", "sessionId", "familyId");

    String expectedTenantId =
        expectedContext.tenantId() == null ? null : expectedContext.tenantId().toString();

    assertThat(responseBody.get("tenantId")).isEqualTo(expectedTenantId);

    Number expiresIn = JsonPath.read(body, "$.expiresIn");

    List<String> cookieHeaders =
        result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
            .filter(value -> value.startsWith(REFRESH_COOKIE + "="))
            .toList();

    assertThat(cookieHeaders).hasSize(1);

    String[] attributes = cookieHeaders.getFirst().split(";\\s*");

    String refreshToken = attributes[0].substring((REFRESH_COOKIE + "=").length());

    assertThat(attributes)
        .contains("Secure", "HttpOnly", "SameSite=Lax", "Path=/api/auth")
        .noneMatch(attribute -> attribute.startsWith("Domain="));

    long maxAge =
        List.of(attributes).stream()
            .filter(attribute -> attribute.startsWith("Max-Age="))
            .map(attribute -> attribute.substring("Max-Age=".length()))
            .mapToLong(Long::parseLong)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Cookie Max-Age was not set."));

    assertThat(maxAge).isPositive().isLessThanOrEqualTo(REFRESH_TTL_SECONDS);

    assertThat(expiresIn.longValue()).isPositive().isLessThanOrEqualTo(ACCESS_TTL_SECONDS);

    assertThat(RefreshTokenGenerator.isValidToken(refreshToken)).isTrue();

    assertThat(accessToken.split("\\.")).hasSize(3);

    return new SessionTokens(accessToken, refreshToken, maxAge);
  }

  private void assertRotation(
      SessionTokens previous,
      SessionTokens current,
      VerifiedRefreshTokenV3 oldMetadata,
      VerifiedRefreshTokenV3 newMetadata) {

    assertThat(current.refreshToken().equals(previous.refreshToken())).isFalse();

    VerifiedAccessToken oldAccess = jwtTokenProvider.verifyAccessToken(previous.accessToken());

    VerifiedAccessToken newAccess = jwtTokenProvider.verifyAccessToken(current.accessToken());

    assertThat(newAccess.tokenId()).isNotEqualTo(oldAccess.tokenId());

    assertThat(newAccess.userId()).isEqualTo(oldAccess.userId());

    assertThat(newMetadata.userId()).isEqualTo(oldMetadata.userId());

    assertThat(newMetadata.familyId()).isEqualTo(oldMetadata.familyId());

    assertThat(oldAccess.context().sessionId()).isEqualTo(oldMetadata.familyId());

    assertThat(newAccess.context().sessionId()).isEqualTo(newMetadata.familyId());

    assertThat(newAccess.context().tenantContext())
        .isEqualTo(oldAccess.context().tenantContext())
        .isEqualTo(newMetadata.tenantContext())
        .isEqualTo(TenantContext.account());

    assertThat(newMetadata.expiresAt()).isEqualTo(oldMetadata.expiresAt());

    assertThat(newMetadata.issuedAt()).isAfterOrEqualTo(oldMetadata.issuedAt());

    String oldKey = tokenKey(previous.refreshToken());

    String newKey = tokenKey(current.refreshToken());

    String familyKey = familyKey(newMetadata.familyId());

    assertThat(redisTemplate.opsForValue().get(oldKey)).contains("|USED|");

    assertThat(redisTemplate.opsForValue().get(newKey)).contains("|ACTIVE|");

    assertThat(redisTemplate.opsForValue().get(familyKey))
        .contains("|ACTIVE|", "|" + refreshTokenHasher.hash(current.refreshToken()) + "|");

    assertAbsoluteExpiration(oldKey, oldMetadata.expiresAt());

    assertAbsoluteExpiration(newKey, oldMetadata.expiresAt());

    assertAbsoluteExpiration(familyKey, oldMetadata.expiresAt());

    assertThat(current.cookieMaxAge())
        .isLessThanOrEqualTo(
            Duration.between(newMetadata.issuedAt(), newMetadata.expiresAt()).toSeconds());

    assertInvalidStoredToken(previous.refreshToken());
  }

  private void assertMe(TestUser user, String accessToken) throws Exception {

    mockMvc
        .perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(user.id()))
        .andExpect(jsonPath("$.email").value(user.email()))
        .andExpect(jsonPath("$.status").value("ACTIVE"));
  }

  private void assertInvalidRefresh(ResultActions actions) throws Exception {

    actions
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_REFRESH_TOKEN_INVALID"))
        .andExpect(RefreshIntegrationTest::assertNoTokens);
  }

  private void assertInvalidStoredToken(String tokenValue) {

    assertThatThrownBy(() -> refreshTokenService.verifyRefreshToken(tokenValue))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));
  }

  private void assertFamilyRevoked(UUID familyId) {

    assertThat(redisTemplate.opsForValue().get(familyKey(familyId))).contains("|REVOKED|");
  }

  private void assertNoRawTokenStored(String tokenValue, UUID familyId) {

    String tokenKey = tokenKey(tokenValue);

    assertThat(redisTemplate.hasKey(TOKEN_PREFIX + tokenValue)).isFalse();

    assertThat(redisTemplate.opsForValue().get(tokenKey)).isNotNull().doesNotContain(tokenValue);

    assertThat(redisTemplate.opsForValue().get(familyKey(familyId)))
        .isNotNull()
        .doesNotContain(tokenValue);
  }

  private void assertAbsoluteExpiration(String key, Instant expectedExpiration) {

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();

    assertThat(redisTemplate.execute(EXPIRATION_SCRIPT, List.of(key)))
        .isEqualTo(expectedExpiration.toEpochMilli());
  }

  private static void assertNoTokens(MvcResult result) throws Exception {

    jsonPath("$.accessToken").doesNotHaveJsonPath().match(result);

    jsonPath("$.refreshToken").doesNotHaveJsonPath().match(result);

    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .noneMatch(value -> value.startsWith(REFRESH_COOKIE + "="));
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

      throw new IllegalStateException("Concurrent refresh start timed out.");
    }
  }

  private record TestUser(Long id, String email) {}

  private record CsrfPair(Cookie cookie, String token) {

    @Override
    public String toString() {

      return "CsrfPair[REDACTED]";
    }
  }

  private record SessionTokens(String accessToken, String refreshToken, long cookieMaxAge) {

    @Override
    public String toString() {

      return "SessionTokens[REDACTED]";
    }
  }
}
