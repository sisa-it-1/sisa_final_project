package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.repository.TenantContextChangeResult;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.security.AuthenticatedSession;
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
import org.springframework.beans.factory.annotation.Qualifier;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;

@SpringBootTest(
    properties = {
      "app.auth.login.cookie.secure=true",
      "app.auth.rate-limit.tenant-context.ip.max-requests=4",
      "app.auth.rate-limit.tenant-context.ip.window=5m",
      "spring.data.redis.timeout=2s",
      "spring.data.redis.connect-timeout=2s"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@Timeout(90)
@DisplayName("会社コンテキスト変更API・同時実行・障害耐性統合テスト")
class TenantContextResilienceIntegrationTest {
  private static final String CONTEXT_URL = "/api/auth/tenant-context";
  private static final String REFRESH_URL = "/api/auth/refresh";
  private static final String CSRF_HEADER = "X-XSRF-TOKEN";
  private static final String REFRESH_COOKIE = "refresh_token";
  private static final String TOKEN_PREFIX = "auth:refresh-token:v3:";
  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";
  private static final List<String> PREFIXES =
      List.of(TOKEN_PREFIX, FAMILY_PREFIX, "auth:rate-limit:");
  private static final String IP = "192.0.2.174";
  private static final int CONTEXT_LIMIT = 4;
  private static final String PASSWORD = "TestPassword123!";
  private static final String LOCAL_NAME = "会社選択テストユーザー";
  private static final DefaultRedisScript<Long> EXPIRATION_SCRIPT =
      new DefaultRedisScript<>("return redis.call('PEXPIRETIME', KEYS[1])", Long.class);

  private final Set<String> fixtureEmails = new HashSet<>();
  private final Set<String> fixtureTenantNames = new HashSet<>();
  private final Map<String, Set<String>> originalKeys = new HashMap<>();

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;
  @Autowired private PasswordEncoder passwordEncoder;
  @MockitoSpyBean private JwtTokenProvider jwtTokenProvider;
  @MockitoSpyBean private RefreshTokenCookieFactory cookieFactory;
  @MockitoSpyBean private RefreshTokenV3Repository repository;

  @Autowired
  @Qualifier("redisContainer") private GenericContainer<?> redisContainer;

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
  @EnumSource(Transition.class)
  @DisplayName("会社Context変更と通常Refreshの競合で対象Familyのみ失効する")
  void competesWithRefresh(Transition transition) throws Exception {
    Session initial = loginAnotherLocal(null);
    Session other = loginAnotherLocal(initial);
    Long a = createTenant(initial.userId());
    Long b = createTenant(initial.userId());
    Session current = transition == Transition.SELECT ? initial : select(initial, a);
    Long target =
        switch (transition) {
          case SELECT -> a;
          case SWITCH -> b;
          case CLEAR -> null;
        };
    TenantContext targetContext =
        target == null ? TenantContext.account() : TenantContext.tenant(target);
    Map<String, RedisEntry> before = authSnapshot();
    List<MvcResult> results =
        race(contextRequest(current, current, target), refreshRequest(current.refresh()));
    assertRotationRace(current, results, targetContext, current.metadata().tenantContext(), before);
    assertMembership(initial.userId(), a);
    assertMembership(initial.userId(), b);
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("異なる会社への同時切替では一度だけRotationし対象Familyを失効する")
  void competesWithAnotherSwitch() throws Exception {
    Session initial = loginAnotherLocal(null);
    Session other = loginAnotherLocal(initial);
    Long a = createTenant(initial.userId());
    Long b = createTenant(initial.userId());
    Long c = createTenant(initial.userId());
    Session current = select(initial, a);
    Map<String, RedisEntry> before = authSnapshot();
    List<MvcResult> results =
        race(contextRequest(current, current, b), contextRequest(current, current, c));
    assertRotationRace(current, results, TenantContext.tenant(b), TenantContext.tenant(c), before);
    for (Long tenant : List.of(a, b, c)) {
      assertMembership(initial.userId(), tenant);
    }
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("会社切替とLogoutの競合では順序にかかわらず対象Familyが失効する")
  void competesWithLogout() throws Exception {
    Session initial = loginAnotherLocal(null);
    Session other = loginAnotherLocal(initial);
    Long a = createTenant(initial.userId());
    Long b = createTenant(initial.userId());
    Session current = select(initial, a);
    Map<String, RedisEntry> before = authSnapshot();
    List<MvcResult> results =
        race(
            contextRequest(current, current, b),
            withCsrf(post("/api/auth/logout"), issueCsrf())
                .cookie(new Cookie(REFRESH_COOKIE, current.refresh())));
    MvcResult changed = results.get(0);
    MvcResult loggedOut = results.get(1);
    status().isNoContent().match(loggedOut);
    header().string(HttpHeaders.CACHE_CONTROL, "no-store").match(loggedOut);
    assertStateless(loggedOut);
    String deletion = cookieHeader(loggedOut, REFRESH_COOKIE);
    assertThat(deletion)
        .startsWith(REFRESH_COOKIE + "=;")
        .contains("Max-Age=0", "Path=/api/auth", "HttpOnly", "Secure", "SameSite=Lax");
    assertThat(loggedOut.getResponse().getContentAsString()).isEmpty();
    if (changed.getResponse().getStatus() == 200) {
      String issued = assertRaceSuccess(changed, current, TenantContext.tenant(b));
      assertCommittedRotation(current, TenantContext.tenant(b), before, "REVOKED", issued);
      rejectUnchanged(refreshRequest(issued), 401, "AUTH_REFRESH_TOKEN_INVALID");
    } else {
      assertError(changed, 401, "AUTH_REFRESH_TOKEN_INVALID");
      Map<String, RedisEntry> expected = new HashMap<>(before);
      String key = familyKey(current.metadata().familyId());
      RedisEntry old = expected.get(key);
      String[] fields = old.value().split("\\|", -1);
      fields[2] = "REVOKED";
      expected.put(key, new RedisEntry(String.join("|", fields), old.expiration()));
      assertThat(authSnapshot()).isEqualTo(expected);
    }
    rejectUnchanged(refreshRequest(current.refresh()), 401, "AUTH_REFRESH_TOKEN_INVALID");
    assertMembership(initial.userId(), a);
    assertMembership(initial.userId(), b);
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("Rotation後のJWT発行失敗では新規Tokenを配送せず対象Familyを補償失効する")
  void compensatesJwtIssuanceFailure() throws Exception {
    Session current = loginAnotherLocal(null);
    Session other = loginAnotherLocal(current);
    Long target = createTenant(current.userId());
    Map<String, RedisEntry> before = authSnapshot();
    doThrow(new IllegalStateException("TEST-JWT-ISSUANCE-FAILURE"))
        .doCallRealMethod()
        .when(jwtTokenProvider)
        .issueAccessToken(eq(current.userId()), any(AccessTokenContext.class));
    MvcResult result = mockMvc.perform(contextRequest(current, current, target)).andReturn();
    assertError(result, 500, "AUTH_TENANT_CONTEXT_OPERATION_FAILED");
    assertThat(result.getResponse().getContentAsString().contains("TEST-JWT-ISSUANCE-FAILURE"))
        .isFalse();
    assertCommittedRotation(current, TenantContext.tenant(target), before, "REVOKED", null);
    rejectUnchanged(refreshRequest(current.refresh()), 401, "AUTH_REFRESH_TOKEN_INVALID");
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("Rotation後のCookie生成失敗では新規Tokenを配送せず対象Familyを補償失効する")
  void compensatesCookieCreationFailure() throws Exception {
    Session current = loginAnotherLocal(null);
    Session other = loginAnotherLocal(current);
    Long target = createTenant(current.userId());
    Map<String, RedisEntry> before = authSnapshot();
    doThrow(new IllegalStateException("TEST-COOKIE-CREATION-FAILURE"))
        .doCallRealMethod()
        .when(cookieFactory)
        .create(any());
    MvcResult result = mockMvc.perform(contextRequest(current, current, target)).andReturn();
    assertError(result, 500, "AUTH_TENANT_CONTEXT_OPERATION_FAILED");
    assertThat(result.getResponse().getContentAsString().contains("TEST-COOKIE-CREATION-FAILURE"))
        .isFalse();
    assertCommittedRotation(current, TenantContext.tenant(target), before, "REVOKED", null);
    rejectUnchanged(refreshRequest(current.refresh()), 401, "AUTH_REFRESH_TOKEN_INVALID");
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("Rotation前のRedis通信例外では503を返し自動再試行しない")
  void failsClosedBeforeRotation() throws Exception {
    Session current = loginAnotherLocal(null);
    Long target = createTenant(current.userId());
    Map<String, RedisEntry> before = authSnapshot();
    doThrow(new RedisConnectionFailureException("TEST-REDIS-BEFORE-ROTATION"))
        .doCallRealMethod()
        .when(repository)
        .changeTenantContext(
            anyString(),
            anyString(),
            any(Instant.class),
            any(AuthenticatedSession.class),
            any(TenantContext.class));
    MvcResult result = mockMvc.perform(contextRequest(current, current, target)).andReturn();
    assertError(result, 503, "AUTH_REFRESH_TOKEN_UNAVAILABLE");
    verify(repository, times(1))
        .changeTenantContext(
            anyString(),
            anyString(),
            any(Instant.class),
            any(AuthenticatedSession.class),
            any(TenantContext.class));
    assertThat(authSnapshot()).isEqualTo(before);
    select(current, target);
  }

  @Test
  @DisplayName("実Redis更新後の通信例外では結果不明のRotationを再試行しない")
  void doesNotRetryAfterCommittedRotationFailure() throws Exception {
    Session current = loginAnotherLocal(null);
    Session other = loginAnotherLocal(current);
    Long target = createTenant(current.userId());
    Map<String, RedisEntry> before = authSnapshot();
    // 実Luaの成功後、Repositoryの戻り値が失われた場合を境界で模擬する。
    doAnswer(
            invocation -> {
              TenantContextChangeResult committed =
                  (TenantContextChangeResult) invocation.callRealMethod();
              assertThat(committed.status().name()).isEqualTo("ROTATED");
              throw new RedisConnectionFailureException("TEST-REDIS-AFTER-ROTATION");
            })
        .doCallRealMethod()
        .when(repository)
        .changeTenantContext(
            anyString(),
            anyString(),
            any(Instant.class),
            any(AuthenticatedSession.class),
            any(TenantContext.class));
    MvcResult result = mockMvc.perform(contextRequest(current, current, target)).andReturn();
    assertError(result, 503, "AUTH_REFRESH_TOKEN_UNAVAILABLE");
    verify(repository, times(1))
        .changeTenantContext(
            anyString(),
            anyString(),
            any(Instant.class),
            any(AuthenticatedSession.class),
            any(TenantContext.class));
    assertCommittedRotation(current, TenantContext.tenant(target), before, "ACTIVE", null);
    assertRejected(contextRequest(current, current, target), 401, "AUTH_REFRESH_TOKEN_INVALID");
    assertCommittedRotation(current, TenantContext.tenant(target), before, "REVOKED", null);
    refresh(other, TenantContext.account());
  }

  @Test
  @DisplayName("実Redisのタイムアウト中はPOSTとDELETEをFail Closedで拒否する")
  void rejectsContextChangesDuringActualRedisTimeout() throws Exception {
    Session current = loginAnotherLocal(null);
    Long target = createTenant(current.userId());
    Map<String, RedisEntry> before = authSnapshot();
    var choose = contextRequest(current, current, target);
    var clear = contextRequest(current, current, null);
    try {
      var pause = redisContainer.execInContainer("redis-cli", "CLIENT", "PAUSE", "15000", "ALL");
      assertThat(pause.getExitCode()).isZero();
      assertThat(pause.getStdout().strip()).isEqualTo("OK");
      for (var request : List.of(choose, clear)) {
        MvcResult result = mockMvc.perform(request).andReturn();
        assertError(result, 503, "AUTH_RATE_LIMIT_UNAVAILABLE");
        header().doesNotExist(HttpHeaders.RETRY_AFTER).match(result);
      }
      verify(repository, never())
          .changeTenantContext(
              anyString(),
              anyString(),
              any(Instant.class),
              any(AuthenticatedSession.class),
              any(TenantContext.class));
    } finally {
      var resume = redisContainer.execInContainer("redis-cli", "CLIENT", "UNPAUSE");
      assertThat(resume.getExitCode()).isZero();
      assertThat(resume.getStdout().strip()).isEqualTo("OK");
    }
    assertThat(authSnapshot()).isEqualTo(before);
    refresh(current, TenantContext.account());
  }

  @Test
  @DisplayName("POSTとDELETEは同一IPの制限を共有し別IPおよびRefreshを妨げない")
  void sharesRateLimitAcrossMethods() throws Exception {
    Session initial = loginAnotherLocal(null);
    Long target = createTenant(initial.userId());
    Session current = initial;
    for (int i = 0; i < CONTEXT_LIMIT / 2; i++) {
      current = select(current, target);
      current = clear(current);
    }
    Map<String, RedisEntry> before = authSnapshot();
    for (var request :
        List.of(contextRequest(current, current, target), contextRequest(current, current, null))) {
      MvcResult result = mockMvc.perform(request).andReturn();
      assertError(result, 429, "AUTH_RATE_LIMIT_EXCEEDED");
      String retry = result.getResponse().getHeader(HttpHeaders.RETRY_AFTER);
      assertThat(retry).isNotNull();
      assertThat(Long.parseLong(retry)).isBetween(1L, 300L);
      assertThat(authSnapshot()).isEqualTo(before);
    }
    Session refreshed = refresh(current, TenantContext.account());
    var alternateIp =
        contextRequest(refreshed, refreshed, target)
            .with(
                request -> {
                  request.setRemoteAddr("192.0.2.175");
                  return request;
                });
    Instant start = clock.instant();
    MvcResult result = perform(alternateIp);
    Session selected =
        extract(
            result,
            refreshed.userId(),
            refreshed.email(),
            refreshed.displayName(),
            TenantContext.tenant(target),
            start,
            clock.instant(),
            true);
    assertThat(selected.metadata().familyId()).isEqualTo(initial.metadata().familyId());
    assertThat(selected.metadata().expiresAt()).isEqualTo(initial.metadata().expiresAt());
    assertToken(tokenKey(refreshed.refresh()), refreshed.metadata(), "USED");
    assertMe(selected);
  }

  @Test
  @DisplayName("成功応答を破棄して旧Cookieを再送するとReuse Detectionで対象Familyのみ失効する")
  void detectsReuseWhenSuccessfulResponseIsDiscarded() throws Exception {
    Session current = loginAnotherLocal(null);
    Session other = loginAnotherLocal(current);
    Long target = createTenant(current.userId());
    Map<String, RedisEntry> before = authSnapshot();
    // MockMvc上で成功応答をクライアントが使用しない状況を模擬する。実ネットワーク切断ではない。
    MvcResult discarded = perform(contextRequest(current, current, target));
    String issued = assertRaceSuccess(discarded, current, TenantContext.tenant(target));
    assertCommittedRotation(current, TenantContext.tenant(target), before, "ACTIVE", issued);
    assertRejected(contextRequest(current, current, target), 401, "AUTH_REFRESH_TOKEN_INVALID");
    assertCommittedRotation(current, TenantContext.tenant(target), before, "REVOKED", issued);
    rejectUnchanged(refreshRequest(issued), 401, "AUTH_REFRESH_TOKEN_INVALID");
    refresh(other, TenantContext.account());
  }

  private MockHttpServletRequestBuilder refreshRequest(String raw) throws Exception {
    return withCsrf(post(REFRESH_URL), issueCsrf()).cookie(new Cookie(REFRESH_COOKIE, raw));
  }

  private List<MvcResult> race(
      MockHttpServletRequestBuilder first, MockHttpServletRequestBuilder second) throws Exception {
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    var executor = Executors.newFixedThreadPool(2);
    try {
      var a = executor.submit(() -> raceRequest(first, ready, start));
      var b = executor.submit(() -> raceRequest(second, ready, start));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
    } finally {
      start.countDown();
      executor.shutdownNow();
      assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
  }

  private MvcResult raceRequest(
      MockHttpServletRequestBuilder request, CountDownLatch ready, CountDownLatch start)
      throws Exception {
    ready.countDown();
    if (!start.await(10, TimeUnit.SECONDS)) {
      throw new IllegalStateException("Concurrent request start timed out.");
    }
    return mockMvc.perform(request).andReturn();
  }

  private void assertRotationRace(
      Session current,
      List<MvcResult> results,
      TenantContext firstTarget,
      TenantContext secondTarget,
      Map<String, RedisEntry> before)
      throws Exception {
    assertThat(results)
        .extracting(result -> result.getResponse().getStatus())
        .containsExactlyInAnyOrder(200, 401);
    int winner = results.get(0).getResponse().getStatus() == 200 ? 0 : 1;
    TenantContext target = winner == 0 ? firstTarget : secondTarget;
    String issued = assertRaceSuccess(results.get(winner), current, target);
    assertError(results.get(1 - winner), 401, "AUTH_REFRESH_TOKEN_INVALID");
    assertCommittedRotation(current, target, before, "REVOKED", issued);
    rejectUnchanged(refreshRequest(issued), 401, "AUTH_REFRESH_TOKEN_INVALID");
    rejectUnchanged(refreshRequest(current.refresh()), 401, "AUTH_REFRESH_TOKEN_INVALID");
  }

  // 競合でFamilyが失効済みでも、成功応答の署名・公開契約とCookieを独立に検証する。
  private String assertRaceSuccess(MvcResult result, Session previous, TenantContext target)
      throws Exception {
    status().isOk().match(result);
    header().string(HttpHeaders.CACHE_CONTROL, "no-store").match(result);
    content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON).match(result);
    assertStateless(result);
    String body = result.getResponse().getContentAsString();
    Map<String, Object> response = JsonPath.read(body, "$");
    assertThat(response.keySet())
        .containsExactlyInAnyOrder(
            "accessToken", "tokenType", "expiresIn", "user", "scope", "tenantId");
    assertThat(response.get("tokenType")).isEqualTo("Bearer");
    assertThat(response.get("scope")).isEqualTo(target.scope().name());
    assertThat(response.get("tenantId"))
        .isEqualTo(target.tenantId() == null ? null : target.tenantId().toString());
    assertThat(((Number) response.get("expiresIn")).longValue()).isBetween(1L, 900L);
    jsonPath("$.user.userId").value(previous.userId()).match(result);
    jsonPath("$.user.email").value(previous.email()).match(result);
    jsonPath("$.user.displayName").value(previous.displayName()).match(result);
    jsonPath("$.user.status").value("ACTIVE").match(result);
    VerifiedAccessToken verified =
        jwtTokenProvider.verifyAccessToken((String) response.get("accessToken"));
    assertThat(verified.userId()).isEqualTo(previous.userId());
    assertThat(verified.context().sessionId()).isEqualTo(previous.metadata().familyId());
    assertThat(verified.context().tenantContext()).isEqualTo(target);
    assertThat(verified.tokenId()).isNotEqualTo(previous.verifiedAccess().tokenId());
    String setCookie = cookieHeader(result, REFRESH_COOKIE);
    String raw = cookieValue(setCookie, REFRESH_COOKIE);
    assertThat(RefreshTokenGenerator.isValidToken(raw)).isTrue();
    assertThat(raw.equals(previous.refresh())).isFalse();
    assertThat(body.contains(raw) || body.contains(previous.refresh())).isFalse();
    List<String> attributes = java.util.Arrays.stream(setCookie.split(";\\s*")).skip(1).toList();
    assertThat(attributes)
        .contains("Secure", "HttpOnly", "SameSite=Lax", "Path=/api/auth")
        .noneMatch(attribute -> attribute.toLowerCase(java.util.Locale.ROOT).startsWith("domain="));
    long maxAge =
        attributes.stream()
            .filter(attribute -> attribute.startsWith("Max-Age="))
            .mapToLong(attribute -> Long.parseLong(attribute.substring("Max-Age=".length())))
            .findFirst()
            .orElseThrow();
    assertThat(maxAge).isPositive().isLessThanOrEqualTo(previous.cookieMaxAge());
    return raw;
  }

  // 対象Familyの変更だけを許可し、独立Sessionを含む他の全認証レコードを完全比較する。
  private void assertCommittedRotation(
      Session previous,
      TenantContext target,
      Map<String, RedisEntry> before,
      String expectedFamilyStatus,
      String issuedRaw) {
    String familyKey = familyKey(previous.metadata().familyId());
    String oldKey = tokenKey(previous.refresh());
    RedisEntry oldFamily = before.get(familyKey);
    String[] oldFields = oldFamily.value().split("\\|", -1);
    String[] fields = familyFields(familyKey);
    assertThat(fields[0]).isEqualTo(oldFields[0]);
    assertThat(fields[1]).isEqualTo(oldFields[1]);
    assertThat(fields[2]).isEqualTo(expectedFamilyStatus);
    assertThat(fields[3]).matches("[0-9a-f]{64}").isNotEqualTo(oldFields[3]);
    assertThat(fields[4]).isEqualTo(oldFields[4]);
    assertThat(fields[5]).isEqualTo(oldFields[5]);
    assertThat(fields[6]).isEqualTo(target.scope().name());
    assertThat(fields[7]).isEqualTo(target.tenantId() == null ? "-" : target.tenantId().toString());
    String newKey = TOKEN_PREFIX + fields[3];
    assertThat(before).doesNotContainKey(newKey);
    assertToken(oldKey, previous.metadata(), "USED");
    assertExpiration(familyKey, previous.metadata().expiresAt());
    assertExpiration(newKey, previous.metadata().expiresAt());
    String newValue = redis.opsForValue().get(newKey);
    assertThat(newValue).isNotNull();
    String[] token = newValue.split("\\|", -1);
    assertThat(token).hasSize(4);
    assertThat(token[0]).isEqualTo(fields[1]);
    assertThat(token[1]).isEqualTo("ACTIVE");
    assertThat(Long.parseLong(token[2]))
        .isGreaterThanOrEqualTo(previous.metadata().issuedAt().toEpochMilli());
    assertThat(token[3]).isEqualTo(fields[5]);
    assertNoRawToken(previous.refresh(), familyKey);
    if (issuedRaw != null) {
      assertThat(tokenKey(issuedRaw)).isEqualTo(newKey);
      assertNoRawToken(issuedRaw, familyKey);
    }
    Map<String, RedisEntry> expected = new HashMap<>(before);
    expected.put(familyKey, new RedisEntry(String.join("|", fields), oldFamily.expiration()));
    String[] used = before.get(oldKey).value().split("\\|", -1);
    used[1] = "USED";
    expected.put(oldKey, new RedisEntry(String.join("|", used), before.get(oldKey).expiration()));
    expected.put(newKey, new RedisEntry(newValue, oldFamily.expiration()));
    assertThat(authSnapshot()).isEqualTo(expected);
    // Token自身がACTIVEでもFamilyの状態によって利用可否が決まる。
    assertThat(repository.findActive(fields[3], clock.instant()).isPresent())
        .isEqualTo("ACTIVE".equals(expectedFamilyStatus));
  }

  private static void assertError(MvcResult result, int httpStatus, String code) throws Exception {
    status().is(httpStatus).match(result);
    jsonPath("$.code").value(code).match(result);
    jsonPath("$.accessToken").doesNotHaveJsonPath().match(result);
    jsonPath("$.refreshToken").doesNotHaveJsonPath().match(result);
    jsonPath("$.refreshTokenCookie").doesNotHaveJsonPath().match(result);
    assertStateless(result);
    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .noneMatch(value -> value.startsWith(REFRESH_COOKIE + "="));
  }

  private enum Transition {
    SELECT,
    SWITCH,
    CLEAR
  }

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
        .andExpect(TenantContextResilienceIntegrationTest::assertStateless)
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                    .noneMatch(value -> value.startsWith(REFRESH_COOKIE + "=")));
  }

  private record RedisEntry(String value, Long expiration) {
    @Override
    public String toString() {
      return "RedisEntry[REDACTED]";
    }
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
        .andExpect(TenantContextResilienceIntegrationTest::assertStateless)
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
        .andExpect(TenantContextResilienceIntegrationTest::assertStateless);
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
            .andExpect(TenantContextResilienceIntegrationTest::assertStateless)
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
