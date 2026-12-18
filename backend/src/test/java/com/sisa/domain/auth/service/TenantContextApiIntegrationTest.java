package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;
import com.sisa.domain.auth.config.GoogleLoginTestConfiguration;
import com.sisa.domain.auth.config.GoogleLoginTestConfiguration.TestGoogleKeys;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "app.auth.google.enabled=true",
      "app.auth.google.client-id=" + GoogleLoginTestConfiguration.CLIENT_ID,
      "app.auth.google.challenge.ttl=5m",
      "app.auth.login.cookie.secure=true",
      "app.auth.rate-limit.google-challenge.ip.max-requests=10000",
      "app.auth.rate-limit.google-login.ip.max-requests=10000",
      "app.auth.rate-limit.tenant-context.ip.max-requests=10000"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestcontainersConfiguration.class, GoogleLoginTestConfiguration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@Timeout(60)
@DisplayName("会社コンテキスト変更API・Local/Googleログイン・MySQL・Redis統合テスト")
class TenantContextApiIntegrationTest {
  private static final String CONTEXT_URL = "/api/auth/tenant-context";
  private static final String REFRESH_URL = "/api/auth/refresh";
  private static final String CSRF_HEADER = "X-XSRF-TOKEN";
  private static final String REFRESH_COOKIE = "refresh_token";
  private static final String CHALLENGE_COOKIE = "google_auth_challenge";
  private static final String TOKEN_PREFIX = "auth:refresh-token:v3:";
  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";
  private static final List<String> PREFIXES =
      List.of(TOKEN_PREFIX, FAMILY_PREFIX, "auth:google:challenge:v1:", "auth:rate-limit:");
  private static final String IP = "192.0.2.173";
  private static final String PASSWORD = "TestPassword123!";
  private static final String LOCAL_NAME = "会社選択テストユーザー";
  private static final String GOOGLE_NAME = "Googleユーザー";
  private static final DefaultRedisScript<Long> EXPIRATION_SCRIPT =
      new DefaultRedisScript<>("return redis.call('PEXPIRETIME', KEYS[1])", Long.class);

  private final Set<String> fixtureEmails = new HashSet<>();
  private final Set<String> fixtureTenantNames = new HashSet<>();
  private final Map<String, Set<String>> originalKeys = new HashMap<>();

  @Autowired private MockMvc mockMvc;
  @Autowired private TestGoogleKeys googleKeys;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private JwtTokenProvider jwtTokenProvider;
  @Autowired private RefreshTokenService refreshTokenService;
  @Autowired private RefreshTokenHasher refreshTokenHasher;

  @Autowired
  @Qualifier("jwtClock") private Clock clock;

  @BeforeEach
  void captureRedisState() {
    PREFIXES.forEach(prefix -> originalKeys.put(prefix, keys(prefix)));
  }

  @AfterEach
  void cleanUp() {
    try {
      // 専用のTestcontainers構成で新規作成された認証キーのみを削除する。
      for (String prefix : PREFIXES) {
        if (originalKeys.containsKey(prefix)) {
          Set<String> created = newKeys(prefix);
          if (!created.isEmpty()) {
            redis.delete(created);
          }
        }
      }
    } finally {
      // INSERT後の失敗でも一意なFixture名から外部キー順に削除する。
      for (String name : fixtureTenantNames) {
        for (Long id :
            jdbc.queryForList("SELECT id FROM tenants WHERE name = ?", Long.class, name)) {
          jdbc.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", id);
          jdbc.update("DELETE FROM tenants WHERE id = ?", id);
        }
      }
      for (String email : fixtureEmails) {
        for (Long id :
            jdbc.queryForList("SELECT id FROM users WHERE email = ?", Long.class, email)) {
          jdbc.update("DELETE FROM oauth_accounts WHERE user_id = ?", id);
          jdbc.update("DELETE FROM local_credentials WHERE user_id = ?", id);
          jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
      }
    }
  }

  @ParameterizedTest(name = "{displayName} [{0}]")
  @EnumSource(LoginMethod.class)
  @DisplayName("ログインから会社選択・切替・解除および各ContextのRefreshまで正常に完了する")
  void completesContextLifecycle(LoginMethod method) throws Exception {
    Session initial = login(method);
    Long a = createTenant(initial.userId());
    Long b = createTenant(initial.userId());
    TenantContext contextA = TenantContext.tenant(a);
    TenantContext contextB = TenantContext.tenant(b);
    Session selected = select(initial, a);
    Session refreshedA = refresh(selected, contextA);
    Session switched = select(refreshedA, b);
    Session refreshedB = refresh(switched, contextB);
    Session cleared = clear(refreshedB);
    Session refreshedAccount = refresh(cleared, TenantContext.account());
    assertThat(refreshedAccount.metadata().familyId()).isEqualTo(initial.metadata().familyId());
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(1);
    assertThat(newKeys(TOKEN_PREFIX)).hasSize(7);
    assertMembership(initial.userId(), a);
    assertMembership(initial.userId(), b);
  }

  @ParameterizedTest(name = "{displayName} [{0}]")
  @EnumSource(LoginMethod.class)
  @DisplayName("同じ会社の再選択でもContextを維持しTokenをRotationする")
  void rotatesOnSameTenantSelection(LoginMethod method) throws Exception {
    Session initial = login(method);
    Long tenantId = createTenant(initial.userId());
    Session selected = select(initial, tenantId);
    Session reselected = select(selected, tenantId);
    assertThat(reselected.metadata().tenantContext()).isEqualTo(TenantContext.tenant(tenantId));
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(1);
    assertThat(newKeys(TOKEN_PREFIX)).hasSize(3);
    assertMembership(initial.userId(), tenantId);
  }

  @ParameterizedTest(name = "{displayName} [{0}]")
  @EnumSource(LoginMethod.class)
  @DisplayName("ACCOUNTからの会社解除でもContextを維持しTokenをRotationする")
  void rotatesOnAccountClear(LoginMethod method) throws Exception {
    Session initial = login(method);
    Long tenantId = createTenant(initial.userId());
    Session cleared = clear(initial);
    assertThat(cleared.metadata().tenantContext()).isEqualTo(TenantContext.account());
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(1);
    assertThat(newKeys(TOKEN_PREFIX)).hasSize(2);
    assertMembership(initial.userId(), tenantId);
  }

  @Test
  @DisplayName("別会社の所属を持たない会員による会社切替を拒否する")
  void rejectsForeignTenantSelection() throws Exception {
    Session first = login(LoginMethod.LOCAL);
    Long ownTenant = createTenant(first.userId());
    Session current = select(first, ownTenant);
    Session other = loginAnotherLocal(null);
    Long foreignTenant = createTenant(other.userId());
    rejectUnchanged(
        contextRequest(current, current, foreignTenant), 403, "ORG_MEMBERSHIP_REQUIRED");
    assertMembership(first.userId(), ownTenant);
    assertMembership(other.userId(), foreignTenant);
    assertThat(membershipCount(first.userId(), foreignTenant)).isZero();
    refresh(current, TenantContext.tenant(ownTenant));
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("無効な会社所属では会社選択できない")
  void rejectsInactiveMembership() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    endMembership(initial.userId(), tenant);
    rejectUnchanged(contextRequest(initial, initial, tenant), 403, "ORG_MEMBERSHIP_REQUIRED");
    assertEndedMembership(initial.userId(), tenant);
    refresh(initial, TenantContext.account());
  }

  @Test
  @DisplayName("有効な所属があっても無効な会社は選択できない")
  void rejectsInactiveTenant() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    deactivateTenant(tenant);
    rejectUnchanged(contextRequest(initial, initial, tenant), 404, "ORG_NOT_FOUND");
    assertMembership(initial.userId(), tenant);
    assertInactiveTenant(tenant);
    refresh(initial, TenantContext.account());
  }

  @Test
  @DisplayName("存在しない会社は所属検証で拒否する")
  void rejectsMissingTenant() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long missing = Long.MAX_VALUE;
    assertThat(
            jdbc.queryForObject("SELECT COUNT(*) FROM tenants WHERE id = ?", Long.class, missing))
        .isZero();
    rejectUnchanged(contextRequest(initial, initial, missing), 403, "ORG_MEMBERSHIP_REQUIRED");
    refresh(initial, TenantContext.account());
  }

  @Test
  @DisplayName("会社所属終了後もACCOUNTへ戻り所属レコードを保持する")
  void clearsAfterMembershipEnds() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    Session selected = select(initial, tenant);
    endMembership(initial.userId(), tenant);
    Session cleared = clear(selected);
    refresh(cleared, TenantContext.account());
    assertEndedMembership(initial.userId(), tenant);
  }

  @Test
  @DisplayName("会社無効化後もACCOUNTへ戻り会社所属を保持する")
  void clearsAfterTenantDeactivation() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    Session selected = select(initial, tenant);
    deactivateTenant(tenant);
    Session cleared = clear(selected);
    refresh(cleared, TenantContext.account());
    assertMembership(initial.userId(), tenant);
    assertInactiveTenant(tenant);
  }

  @Test
  @DisplayName("停止された会員の署名済みJWTでも会社変更を拒否する")
  void rejectsSuspendedUser() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    assertThat(
            jdbc.update(
                """
        UPDATE users SET status = 'SUSPENDED', updated_at = CURRENT_TIMESTAMP(6)
        WHERE id = ?
        """,
                initial.userId()))
        .isEqualTo(1);
    rejectUnchanged(contextRequest(initial, initial, tenant), 401, "AUTH_ACCESS_TOKEN_INVALID");
    rejectUnchanged(contextRequest(initial, initial, null), 401, "AUTH_ACCESS_TOKEN_INVALID");
    assertMembership(initial.userId(), tenant);
  }

  @Test
  @DisplayName("別会員のACTIVE Cookieを拒否し両方のFamilyを維持する")
  void rejectsOtherUsersCookie() throws Exception {
    Session first = login(LoginMethod.LOCAL);
    Session other = loginAnotherLocal(null);
    assertThat(first.userId()).isNotEqualTo(other.userId());
    Long tenant = createTenant(first.userId());
    rejectUnchanged(contextRequest(first, other, tenant), 401, "AUTH_REFRESH_TOKEN_INVALID");
    refresh(first, TenantContext.account());
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("同一会員でも別SessionのACTIVE Cookieによる会社変更を拒否する")
  void rejectsOtherSessionCookie() throws Exception {
    Session first = login(LoginMethod.LOCAL);
    Session other = loginAnotherLocal(first);
    Long tenant = createTenant(first.userId());
    rejectUnchanged(contextRequest(first, other, tenant), 401, "AUTH_REFRESH_TOKEN_INVALID");
    rejectUnchanged(contextRequest(first, other, null), 401, "AUTH_REFRESH_TOKEN_INVALID");
    refresh(first, TenantContext.account());
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("別FamilyのUSED Cookieを送信してもそのFamilyを失効させない")
  void rejectsOtherFamilyUsedCookieWithoutRevocation() throws Exception {
    Session first = login(LoginMethod.LOCAL);
    Session other = loginAnotherLocal(first);
    Session rotatedOther = refresh(other, TenantContext.account());
    Long tenant = createTenant(first.userId());
    assertToken(tokenKey(other.refresh()), other.metadata(), "USED");
    rejectUnchanged(contextRequest(first, other, tenant), 401, "AUTH_REFRESH_TOKEN_INVALID");
    refresh(first, TenantContext.account());
    refresh(rotatedOther, TenantContext.account());
  }

  @Test
  @DisplayName("古いContextのJWTと現在のCookieの組合せを409で拒否する")
  void rejectsStaleContextWithCurrentCookie() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long a = createTenant(initial.userId());
    Long b = createTenant(initial.userId());
    Session selected = select(initial, a);
    rejectUnchanged(contextRequest(initial, selected, b), 409, "AUTH_TENANT_CONTEXT_CONFLICT");
    rejectUnchanged(contextRequest(initial, selected, null), 409, "AUTH_TENANT_CONTEXT_CONFLICT");
    Session switched = select(selected, b);
    refresh(switched, TenantContext.tenant(b));
  }

  @Test
  @DisplayName("同一FamilyのUSED Cookieでは古いContextでも対象Familyだけを失効させる")
  void revokesOnlyReusedFamilyBeforeContextConflict() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Session other = loginAnotherLocal(initial);
    Long a = createTenant(initial.userId());
    Long b = createTenant(initial.userId());
    Session selected = select(initial, a);
    Map<String, RedisEntry> expected = authSnapshot();
    String key = familyKey(initial.metadata().familyId());
    RedisEntry previous = expected.get(key);
    String[] fields = familyFields(key);
    assertThat(fields[2]).isEqualTo("ACTIVE");
    fields[2] = "REVOKED";
    expected.put(key, new RedisEntry(String.join("|", fields), previous.expiration()));
    assertRejected(contextRequest(initial, initial, b), 401, "AUTH_REFRESH_TOKEN_INVALID");
    assertThat(authSnapshot()).isEqualTo(expected);
    rejectUnchanged(
        withCsrf(post(REFRESH_URL), issueCsrf())
            .cookie(new Cookie(REFRESH_COOKIE, selected.refresh())),
        401,
        "AUTH_REFRESH_TOKEN_INVALID");
    refresh(other, TenantContext.account());
    assertMembership(initial.userId(), a);
    assertMembership(initial.userId(), b);
  }

  @Test
  @DisplayName("所属検証に失敗したUSED CookieではReuse Detectionを実行しない")
  void rejectsUnauthorizedTargetBeforeReuseDetection() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    Session selected = select(initial, tenant);
    Long missing = Long.MAX_VALUE;
    assertThat(
            jdbc.queryForObject("SELECT COUNT(*) FROM tenants WHERE id = ?", Long.class, missing))
        .isZero();
    rejectUnchanged(contextRequest(initial, initial, missing), 403, "ORG_MEMBERSHIP_REQUIRED");
    refresh(selected, TenantContext.tenant(tenant));
  }

  @Test
  @DisplayName("数値型tenantIdは実際のSessionを変更せず拒否する")
  void rejectsNumericTenantIdWithoutMutation() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    var request =
        withCsrf(post(CONTEXT_URL), issueCsrf())
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + initial.access())
            .cookie(new Cookie(REFRESH_COOKIE, initial.refresh()))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tenantId\":" + tenant + "}");
    rejectUnchanged(request, 400, "COMMON_INVALID_REQUEST");
    refresh(initial, TenantContext.account());
  }

  @Test
  @DisplayName("Bearerがない会社変更リクエストはSessionを変更しない")
  void rejectsMissingBearerWithoutMutation() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    var request =
        withCsrf(post(CONTEXT_URL), issueCsrf())
            .cookie(new Cookie(REFRESH_COOKIE, initial.refresh()))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tenantId\":\"" + tenant + "\"}");
    rejectUnchanged(request, 401, "SECURITY_UNAUTHORIZED");
    refresh(initial, TenantContext.account());
  }

  @Test
  @DisplayName("CSRF Headerがない会社変更リクエストはSessionを変更しない")
  void rejectsMissingCsrfWithoutMutation() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    CsrfPair csrf = issueCsrf();
    var request =
        post(CONTEXT_URL)
            .cookie(csrf.cookie(), new Cookie(REFRESH_COOKIE, initial.refresh()))
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + initial.access())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tenantId\":\"" + tenant + "\"}");
    rejectUnchanged(request, 403, "SECURITY_ACCESS_DENIED");
    refresh(initial, TenantContext.account());
  }

  @Test
  @DisplayName("Refresh Cookieがない会社変更リクエストはSessionを変更しない")
  void rejectsMissingRefreshCookieWithoutMutation() throws Exception {
    Session initial = login(LoginMethod.LOCAL);
    Long tenant = createTenant(initial.userId());
    var request =
        withCsrf(post(CONTEXT_URL), issueCsrf())
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + initial.access())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tenantId\":\"" + tenant + "\"}");
    rejectUnchanged(request, 401, "AUTH_REFRESH_TOKEN_INVALID");
    refresh(initial, TenantContext.account());
  }

  // 初回ログインの検証を変更せず、別会員または同一会員の追加Sessionを発行する。
  private Session loginAnotherLocal(Session existing) throws Exception {
    String email =
        existing == null ? "context-api-" + UUID.randomUUID() + "@example.com" : existing.email();
    if (existing == null) {
      fixtureEmails.add(email);
      createLocalUser(email);
    }
    Long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    assertThat(id).isNotNull().isPositive();
    Set<String> expectedTokens = keys(TOKEN_PREFIX);
    Set<String> expectedFamilies = keys(FAMILY_PREFIX);
    var request =
        withCsrf(post("/api/auth/login"), issueCsrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
    Instant before = clock.instant();
    MvcResult result = perform(request);
    Instant after = clock.instant();
    Session session =
        extract(result, id, email, LOCAL_NAME, TenantContext.account(), before, after, false);
    assertThat(expectedTokens.add(tokenKey(session.refresh()))).isTrue();
    assertThat(expectedFamilies.add(familyKey(session.metadata().familyId()))).isTrue();
    assertThat(keys(TOKEN_PREFIX)).isEqualTo(expectedTokens);
    assertThat(keys(FAMILY_PREFIX)).isEqualTo(expectedFamilies);
    if (existing != null) {
      assertThat(session.userId()).isEqualTo(existing.userId());
      assertThat(session.metadata().familyId()).isNotEqualTo(existing.metadata().familyId());
    }
    assertMe(session);
    return session;
  }

  private MockHttpServletRequestBuilder contextRequest(Session bearer, Session cookie, Long target)
      throws Exception {
    var request =
        target == null
            ? delete(CONTEXT_URL)
            : post(CONTEXT_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tenantId\":\"" + target + "\"}");
    return withCsrf(request, issueCsrf())
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer.access())
        .cookie(new Cookie(REFRESH_COOKIE, cookie.refresh()));
  }

  // Rate Limitのカウンターは変化し得るため、認証TokenとFamilyの実データおよび絶対TTLのみを比較する。
  private Map<String, RedisEntry> authSnapshot() {
    Map<String, RedisEntry> snapshot = new HashMap<>();
    for (String prefix : List.of(TOKEN_PREFIX, FAMILY_PREFIX)) {
      for (String key : keys(prefix)) {
        String value = redis.opsForValue().get(key);
        Long expiration = redis.execute(EXPIRATION_SCRIPT, List.of(key));
        assertThat(value).isNotNull();
        assertThat(expiration).isNotNull().isPositive();
        snapshot.put(key, new RedisEntry(value, expiration));
      }
    }
    return snapshot;
  }

  private void rejectUnchanged(MockHttpServletRequestBuilder request, int httpStatus, String code)
      throws Exception {
    Map<String, RedisEntry> before = authSnapshot();
    assertRejected(request, httpStatus, code);
    assertThat(authSnapshot()).isEqualTo(before);
  }

  private void assertRejected(MockHttpServletRequestBuilder request, int httpStatus, String code)
      throws Exception {
    mockMvc
        .perform(request)
        .andExpect(status().is(httpStatus))
        .andExpect(jsonPath("$.code").value(code))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshTokenCookie").doesNotHaveJsonPath())
        .andExpect(TenantContextApiIntegrationTest::assertStateless)
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                    .noneMatch(value -> value.startsWith(REFRESH_COOKIE + "=")));
  }

  private void endMembership(Long userId, Long tenantId) {
    assertThat(
            jdbc.update(
                """
        UPDATE tenant_memberships SET status = 'INACTIVE', ended_at = CURRENT_TIMESTAMP(6),
            updated_at = CURRENT_TIMESTAMP(6) WHERE user_id = ? AND tenant_id = ?
        """,
                userId,
                tenantId))
        .isEqualTo(1);
  }

  private void deactivateTenant(Long tenantId) {
    assertThat(
            jdbc.update(
                """
        UPDATE tenants SET status = 'INACTIVE', updated_at = CURRENT_TIMESTAMP(6)
        WHERE id = ?
        """,
                tenantId))
        .isEqualTo(1);
  }

  private void assertInactiveTenant(Long tenantId) {
    assertThat(
            jdbc.queryForObject("SELECT status FROM tenants WHERE id = ?", String.class, tenantId))
        .isEqualTo("INACTIVE");
  }

  private void assertEndedMembership(Long userId, Long tenantId) {
    assertThat(
            jdbc.queryForObject(
                """
        SELECT COUNT(*) FROM tenant_memberships WHERE user_id = ? AND tenant_id = ?
            AND role = 'MEMBER' AND status = 'INACTIVE' AND ended_at IS NOT NULL
        """,
                Long.class,
                userId,
                tenantId))
        .isEqualTo(1L);
  }

  private Long membershipCount(Long userId, Long tenantId) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM tenant_memberships WHERE user_id = ? AND tenant_id = ?",
        Long.class,
        userId,
        tenantId);
  }

  private record RedisEntry(String value, Long expiration) {
    @Override
    public String toString() {
      return "RedisEntry[REDACTED]";
    }
  }

  private Session login(LoginMethod method) throws Exception {
    String email =
        "context-api-"
            + UUID.randomUUID()
            + (method == LoginMethod.GOOGLE ? "@gmail.com" : "@example.com");
    fixtureEmails.add(email);
    MockHttpServletRequestBuilder request;
    String displayName;
    if (method == LoginMethod.LOCAL) {
      createLocalUser(email);
      displayName = LOCAL_NAME;
      request =
          withCsrf(post("/api/auth/login"), issueCsrf())
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
    } else {
      displayName = GOOGLE_NAME;
      CsrfPair csrf = issueCsrf();
      MvcResult challenge =
          mockMvc
              .perform(withCsrf(post("/api/auth/google/challenge"), csrf))
              .andExpect(status().isOk())
              .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
              .andExpect(jsonPath("$.nonce").isNotEmpty())
              .andExpect(TenantContextApiIntegrationTest::assertStateless)
              .andReturn();
      String nonce = JsonPath.read(challenge.getResponse().getContentAsString(), "$.nonce");
      String challengeValue =
          cookieValue(cookieHeader(challenge, CHALLENGE_COOKIE), CHALLENGE_COOKIE);
      String credential = googleKeys.signed("context-api-" + UUID.randomUUID(), email, nonce);
      request =
          withCsrf(post("/api/auth/google/login"), csrf)
              .cookie(new Cookie(CHALLENGE_COOKIE, challengeValue))
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"credential\":\"" + credential + "\"}");
    }
    Instant before = clock.instant();
    MvcResult result = perform(request);
    Instant after = clock.instant();
    if (method == LoginMethod.GOOGLE) {
      googleKeys.verifyPublicKeyRequest();
      assertThat(cookieHeader(result, CHALLENGE_COOKIE))
          .startsWith(CHALLENGE_COOKIE + "=;")
          .contains("Max-Age=0");
      assertThat(newKeys("auth:google:challenge:v1:")).isEmpty();
    }
    Long userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    assertThat(userId).isNotNull().isPositive();
    Session session =
        extract(result, userId, email, displayName, TenantContext.account(), before, after, false);
    assertThat(newKeys(FAMILY_PREFIX)).containsExactly(familyKey(session.metadata().familyId()));
    assertThat(newKeys(TOKEN_PREFIX)).containsExactly(tokenKey(session.refresh()));
    assertMe(session);
    return session;
  }

  private Session select(Session previous, Long tenantId) throws Exception {
    return rotate(
        previous,
        post(CONTEXT_URL)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tenantId\":\"" + tenantId + "\"}"),
        TenantContext.tenant(tenantId),
        true);
  }

  private Session clear(Session previous) throws Exception {
    return rotate(previous, delete(CONTEXT_URL), TenantContext.account(), true);
  }

  private Session refresh(Session previous, TenantContext context) throws Exception {
    return rotate(previous, post(REFRESH_URL), context, false);
  }

  private Session rotate(
      Session previous,
      MockHttpServletRequestBuilder request,
      TenantContext target,
      boolean bearerRequired)
      throws Exception {
    // 旧Tokenは送信前に参照し、USEDになった後は再利用しない。
    String oldKey = tokenKey(previous.refresh());
    String familyKey = familyKey(previous.metadata().familyId());
    String[] oldFamily = familyFields(familyKey);
    Set<String> beforeTokens = keys(TOKEN_PREFIX);
    Set<String> beforeFamilies = keys(FAMILY_PREFIX);
    assertThat(oldFamily[3]).isEqualTo(refreshTokenHasher.hash(previous.refresh()));
    assertExpiration(oldKey, previous.metadata().expiresAt());
    assertExpiration(familyKey, previous.metadata().expiresAt());
    request = withCsrf(request, issueCsrf()).cookie(new Cookie(REFRESH_COOKIE, previous.refresh()));
    if (bearerRequired) {
      request.header(HttpHeaders.AUTHORIZATION, "Bearer " + previous.access());
    }
    Instant before = clock.instant();
    MvcResult result = perform(request);
    Instant after = clock.instant();
    Session current =
        extract(
            result,
            previous.userId(),
            previous.email(),
            previous.displayName(),
            target,
            before,
            after,
            true);
    assertThat(current.refresh().equals(previous.refresh())).isFalse();
    assertThat(current.verifiedAccess().tokenId())
        .isNotEqualTo(previous.verifiedAccess().tokenId());
    assertThat(current.metadata().familyId()).isEqualTo(previous.metadata().familyId());
    assertThat(current.metadata().expiresAt()).isEqualTo(previous.metadata().expiresAt());
    assertThat(current.metadata().issuedAt()).isAfterOrEqualTo(previous.metadata().issuedAt());
    assertThat(current.cookieMaxAge()).isLessThanOrEqualTo(previous.cookieMaxAge());
    assertThat(result.getResponse().getContentAsString().contains(previous.refresh())).isFalse();
    assertToken(oldKey, previous.metadata(), "USED");
    assertNoRawToken(previous.refresh(), familyKey);
    String[] newFamily = familyFields(familyKey);
    assertThat(newFamily[4]).isEqualTo(oldFamily[4]);
    assertThat(newFamily[5]).isEqualTo(oldFamily[5]);
    assertThat(newFamily[3]).isNotEqualTo(oldFamily[3]);
    assertThat(keys(FAMILY_PREFIX)).isEqualTo(beforeFamilies);
    Set<String> expectedTokens = new HashSet<>(beforeTokens);
    expectedTokens.add(tokenKey(current.refresh()));
    assertThat(keys(TOKEN_PREFIX)).isEqualTo(expectedTokens);
    assertMe(current);
    return current;
  }

  private MvcResult perform(MockHttpServletRequestBuilder request) throws Exception {
    return mockMvc
        .perform(request)
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(TenantContextApiIntegrationTest::assertStateless)
        .andReturn();
  }

  private Session extract(
      MvcResult result,
      Long userId,
      String email,
      String displayName,
      TenantContext expected,
      Instant before,
      Instant after,
      boolean rotation)
      throws Exception {
    String body = result.getResponse().getContentAsString();
    Map<String, Object> response = JsonPath.read(body, "$");
    assertThat(response.keySet())
        .containsExactlyInAnyOrder(
            "accessToken", "tokenType", "expiresIn", "user", "scope", "tenantId");
    assertThat(response.get("tokenType")).isEqualTo("Bearer");
    assertThat(response.get("scope")).isEqualTo(expected.scope().name());
    String tenantId = expected.tenantId() == null ? null : expected.tenantId().toString();
    assertThat(response.get("tenantId")).isEqualTo(tenantId);
    Map<String, Object> user = JsonPath.read(body, "$.user");
    assertThat(user.keySet()).containsExactlyInAnyOrder("userId", "email", "displayName", "status");
    assertThat(user.get("userId")).isInstanceOf(Number.class);
    assertThat(((Number) user.get("userId")).longValue()).isEqualTo(userId.longValue());
    assertThat(user.get("email")).isEqualTo(email);
    assertThat(user.get("displayName")).isEqualTo(displayName);
    assertThat(user.get("status")).isEqualTo("ACTIVE");
    assertThat(response.get("accessToken")).isInstanceOf(String.class);
    String access = (String) response.get("accessToken");
    VerifiedAccessToken verified = jwtTokenProvider.verifyAccessToken(access);
    assertThat(verified.userId()).isEqualTo(userId);
    assertThat(verified.tokenId()).isNotBlank();
    assertThat(verified.context().tenantContext()).isEqualTo(expected);
    // 実署名の検証に加え、公開Claimの型とACCOUNTでのtenant_id欠落を確認する。
    var claims = SignedJWT.parse(access).getJWTClaimsSet();
    assertThat(claims.getSubject()).isEqualTo(userId.toString());
    assertThat(claims.getJWTID()).isEqualTo(verified.tokenId());
    assertThat(claims.getClaim("scope")).isEqualTo(expected.scope().name());
    if (tenantId == null) {
      assertThat(claims.getClaims()).doesNotContainKey("tenant_id");
    } else {
      assertThat(claims.getClaim("tenant_id")).isEqualTo(tenantId);
    }
    String cookieHeader = cookieHeader(result, REFRESH_COOKIE);
    String raw = cookieValue(cookieHeader, REFRESH_COOKIE);
    assertThat(RefreshTokenGenerator.isValidToken(raw)).isTrue();
    assertThat(body.contains(raw)).isFalse();
    List<String> attributes = java.util.Arrays.stream(cookieHeader.split(";\\s*")).skip(1).toList();
    assertThat(attributes)
        .contains("Secure", "HttpOnly", "SameSite=Lax", "Path=/api/auth")
        .noneMatch(attribute -> attribute.toLowerCase(java.util.Locale.ROOT).startsWith("domain="));
    long maxAge =
        attributes.stream()
            .filter(attribute -> attribute.startsWith("Max-Age="))
            .mapToLong(attribute -> Long.parseLong(attribute.substring("Max-Age=".length())))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Max-Age is missing"));
    VerifiedRefreshTokenV3 metadata = refreshTokenService.verifyRefreshToken(raw);
    assertThat(metadata.userId()).isEqualTo(userId.longValue());
    assertThat(metadata.tenantContext()).isEqualTo(expected);
    assertThat(verified.context().sessionId()).isEqualTo(metadata.familyId());
    assertThat(claims.getClaim("sid")).isEqualTo(metadata.familyId().toString());
    assertRemainingLifetime(maxAge, metadata.expiresAt(), before, after);
    assertThat(response.get("expiresIn")).isInstanceOf(Number.class);
    long expiresIn = ((Number) response.get("expiresIn")).longValue();
    assertThat(expiresIn).isBetween(1L, 900L);
    if (rotation) {
      assertRemainingLifetime(expiresIn, verified.expiresAt(), before, after);
    }
    String familyKey = familyKey(metadata.familyId());
    String[] family = familyFields(familyKey);
    assertThat(family[0]).isEqualTo(userId.toString());
    assertThat(family[1]).isEqualTo(metadata.familyId().toString());
    assertThat(family[2]).isEqualTo("ACTIVE");
    assertThat(family[3]).isEqualTo(refreshTokenHasher.hash(raw));
    assertThat(Long.parseLong(family[4])).isLessThanOrEqualTo(metadata.issuedAt().toEpochMilli());
    assertThat(family[5]).isEqualTo(Long.toString(metadata.expiresAt().toEpochMilli()));
    assertThat(family[6]).isEqualTo(expected.scope().name());
    assertThat(family[7]).isEqualTo(tenantId == null ? "-" : tenantId);
    assertToken(tokenKey(raw), metadata, "ACTIVE");
    assertExpiration(familyKey, metadata.expiresAt());
    assertNoRawToken(raw, familyKey);
    return new Session(userId, email, displayName, access, raw, maxAge, verified, metadata);
  }

  private static void assertRemainingLifetime(
      long actual, Instant expiration, Instant before, Instant after) {
    assertThat(actual)
        .isPositive()
        .isBetween(
            Math.max(1L, Duration.between(after, expiration).toSeconds()),
            Duration.between(before, expiration).toSeconds());
  }

  private void assertToken(String key, VerifiedRefreshTokenV3 metadata, String state) {
    String value = redis.opsForValue().get(key);
    assertThat(value).isNotNull();
    assertThat(value.split("\\|", -1))
        .containsExactly(
            metadata.familyId().toString(),
            state,
            Long.toString(metadata.issuedAt().toEpochMilli()),
            Long.toString(metadata.expiresAt().toEpochMilli()));
    assertExpiration(key, metadata.expiresAt());
  }

  private String[] familyFields(String key) {
    String value = redis.opsForValue().get(key);
    assertThat(value).isNotNull();
    String[] fields = value.split("\\|", -1);
    assertThat(fields).hasSize(8);
    return fields;
  }

  private void assertExpiration(String key, Instant expiration) {
    assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();
    assertThat(redis.execute(EXPIRATION_SCRIPT, List.of(key))).isEqualTo(expiration.toEpochMilli());
  }

  private void assertNoRawToken(String raw, String familyKey) {
    assertThat(redis.hasKey(TOKEN_PREFIX + raw)).isFalse();
    String tokenValue = redis.opsForValue().get(tokenKey(raw));
    String familyValue = redis.opsForValue().get(familyKey);
    assertThat(tokenValue != null && !tokenValue.contains(raw)).isTrue();
    assertThat(familyValue != null && !familyValue.contains(raw)).isTrue();
  }

  private void assertMe(Session session) throws Exception {
    mockMvc
        .perform(
            get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + session.access()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(session.userId()))
        .andExpect(jsonPath("$.email").value(session.email()))
        .andExpect(jsonPath("$.displayName").value(session.displayName()))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(TenantContextApiIntegrationTest::assertStateless);
  }

  private static void assertStateless(MvcResult result) {
    assertThat(result.getRequest().getSession(false)).isNull();
    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .noneMatch(value -> value.startsWith("JSESSIONID="));
  }

  private CsrfPair issueCsrf() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/api/auth/csrf"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.headerName").value(CSRF_HEADER))
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andExpect(TenantContextApiIntegrationTest::assertStateless)
            .andReturn();
    Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
    assertThat(cookie).isNotNull();
    return new CsrfPair(
        cookie, JsonPath.read(result.getResponse().getContentAsString(), "$.token"));
  }

  private MockHttpServletRequestBuilder withCsrf(
      MockHttpServletRequestBuilder request, CsrfPair csrf) {
    return request
        .with(
            servletRequest -> {
              servletRequest.setRemoteAddr(IP);
              return servletRequest;
            })
        .cookie(csrf.cookie())
        .header(CSRF_HEADER, csrf.token());
  }

  private static String cookieHeader(MvcResult result, String name) {
    List<String> headers =
        result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
            .filter(value -> value.startsWith(name + "="))
            .toList();
    assertThat(headers.size()).as("Cookie count: %s", name).isEqualTo(1);
    return headers.getFirst();
  }

  private static String cookieValue(String header, String name) {
    return header.split(";", 2)[0].substring(name.length() + 1);
  }

  private void createLocalUser(String email) {
    assertThat(
            jdbc.update(
                """
        INSERT INTO users (email, display_name, status, email_verified_at, created_at, updated_at)
        VALUES (?, ?, 'ACTIVE', ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
                email,
                LOCAL_NAME,
                Timestamp.from(Instant.now())))
        .isEqualTo(1);
    Long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    assertThat(id).isNotNull().isPositive();
    assertThat(
            jdbc.update(
                """
        INSERT INTO local_credentials (user_id, password_hash, created_at, updated_at)
        VALUES (?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
                id,
                passwordEncoder.encode(PASSWORD)))
        .isEqualTo(1);
  }

  private Long createTenant(Long userId) {
    String name = "context-api-" + UUID.randomUUID();
    fixtureTenantNames.add(name);
    assertThat(
            jdbc.update(
                """
        INSERT INTO tenants (name, status, created_at, updated_at)
        VALUES (?, 'ACTIVE', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
                name))
        .isEqualTo(1);
    Long id = jdbc.queryForObject("SELECT id FROM tenants WHERE name = ?", Long.class, name);
    assertThat(id).isNotNull().isPositive();
    assertThat(
            jdbc.update(
                """
        INSERT INTO tenant_memberships (tenant_id, user_id, role, status, joined_at, ended_at, created_at, updated_at)
        VALUES (?, ?, 'MEMBER', 'ACTIVE', CURRENT_TIMESTAMP(6), NULL, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
                id,
                userId))
        .isEqualTo(1);
    return id;
  }

  private void assertMembership(Long userId, Long tenantId) {
    assertThat(
            jdbc.queryForObject(
                """
        SELECT COUNT(*) FROM tenant_memberships
        WHERE user_id = ? AND tenant_id = ? AND role = 'MEMBER' AND status = 'ACTIVE' AND ended_at IS NULL
        """,
                Long.class,
                userId,
                tenantId))
        .isEqualTo(1L);
  }

  private String tokenKey(String raw) {
    return TOKEN_PREFIX + refreshTokenHasher.hash(raw);
  }

  private static String familyKey(UUID id) {
    return FAMILY_PREFIX + id;
  }

  private Set<String> keys(String prefix) {
    Set<String> found = redis.keys(prefix + "*");
    assertThat(found).isNotNull();
    return new HashSet<>(found);
  }

  private Set<String> newKeys(String prefix) {
    Set<String> created = keys(prefix);
    created.removeAll(originalKeys.get(prefix));
    return created;
  }

  private enum LoginMethod {
    LOCAL,
    GOOGLE
  }

  private record CsrfPair(Cookie cookie, String token) {
    @Override
    public String toString() {
      return "CsrfPair[REDACTED]";
    }
  }

  private record Session(
      Long userId,
      String email,
      String displayName,
      String access,
      String refresh,
      long cookieMaxAge,
      VerifiedAccessToken verifiedAccess,
      VerifiedRefreshTokenV3 metadata) {
    @Override
    public String toString() {
      return "Session[REDACTED]";
    }
  }
}
