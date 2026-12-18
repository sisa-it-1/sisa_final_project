package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;
import com.sisa.domain.auth.config.JwtProperties;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "app.auth.login.cookie.secure=true",
      "app.auth.rate-limit.tenant-context.ip.max-requests=10000"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@Timeout(60)
@DisplayName("会社コンテキスト変更と組織・業務APIの実連携統合テスト")
class TenantContextDomainIntegrationTest {
  private static final String MEMBERSHIPS_URL = "/api/organizations/me/memberships";
  private static final String CONTEXT_URL = "/api/auth/tenant-context";
  private static final String REFRESH_URL = "/api/auth/refresh";
  private static final String CSRF_HEADER = "X-XSRF-TOKEN";
  private static final String REFRESH_COOKIE = "refresh_token";
  private static final String TOKEN_PREFIX = "auth:refresh-token:v3:";
  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";
  private static final List<String> PREFIXES =
      List.of(TOKEN_PREFIX, FAMILY_PREFIX, "auth:rate-limit:");
  private static final String IP = "192.0.2.175";
  private static final String PASSWORD = "TestPassword123!";
  private static final String LOCAL_NAME = "会社選択テストユーザー";
  private static final DefaultRedisScript<Long> EXPIRATION_SCRIPT =
      new DefaultRedisScript<>("return redis.call('PEXPIRETIME', KEYS[1])", Long.class);

  private final Set<String> fixtureEmails = new HashSet<>();
  private final Set<String> fixtureTenantNames = new HashSet<>();
  private final Map<String, Set<String>> originalKeys = new HashMap<>();

  @Autowired private MockMvc mockMvc;
  @Autowired private JwtProperties jwtProperties;

  @Autowired
  @Qualifier("jwtEncoder") private JwtEncoder jwtEncoder;

  @Autowired
  @Qualifier("jwtDecoder") private JwtDecoder jwtDecoder;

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
          jdbc.update("DELETE FROM task_assignments WHERE tenant_id = ?", id);
          jdbc.update("DELETE FROM tasks WHERE tenant_id = ?", id);
          jdbc.update("DELETE FROM branch_memberships WHERE tenant_id = ?", id);
          jdbc.update("DELETE FROM branches WHERE tenant_id = ?", id);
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

  @Test
  @DisplayName("ACCOUNTの業務API拒否と現行所属一覧経路のScope制約を確認する")
  void deniesBusinessApisInAccountScope() throws Exception {
    Session account = loginAnotherLocal(null);
    Long tenant = createTenant(account.userId());
    promote(account, tenant);
    assertMe(account);
    rejectUnchanged(businessGet(account, tasks(tenant)), 403, "SECURITY_ACCESS_DENIED");
    rejectUnchanged(businessGet(account, assignments(tenant)), 403, "SECURITY_ACCESS_DENIED");
    rejectUnchanged(taskCreate(account, tenant, "blocked"), 403, "SECURITY_ACCESS_DENIED");
    // 現行Controllerの経路はACCOUNT例外の /api/tenants/me と一致しない。
    // この確認は現状の制約を記録するもので、会社選択前の一覧取得を保証しない。
    rejectUnchanged(businessGet(account, MEMBERSHIPS_URL), 403, "SECURITY_ACCESS_DENIED");
    assertThat(taskCount(tenant)).isZero();
  }

  @Test
  @DisplayName("TENANTで本人の有効な会社所属のみを実際の組織APIから取得できる")
  void listsOnlyActiveMembershipsForAuthenticatedUser() throws Exception {
    Session account = loginAnotherLocal(null);
    Long a = createTenant(account.userId());
    Long b = createTenant(account.userId());
    Long ended = createTenant(account.userId());
    Long inactive = createTenant(account.userId());
    Session other = loginAnotherLocal(null);
    Long foreign = createTenant(other.userId());
    promote(account, a);
    endMembership(account.userId(), ended);
    deactivateTenant(inactive);
    Session selected = select(account, a);
    Map<String, RedisEntry> before = authSnapshot();
    MvcResult result =
        mockMvc
            .perform(businessGet(selected, MEMBERSHIPS_URL))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(TenantContextDomainIntegrationTest::assertStateless)
            .andReturn();
    List<Map<String, Object>> memberships =
        JsonPath.read(result.getResponse().getContentAsString(), "$");
    assertThat(memberships).hasSize(2);
    Map<Long, String> roles = new HashMap<>();
    for (Map<String, Object> membership : memberships) {
      Long id = ((Number) membership.get("tenantId")).longValue();
      assertThat(membership.get("tenantName"))
          .isEqualTo(
              jdbc.queryForObject("SELECT name FROM tenants WHERE id = ?", String.class, id));
      roles.put(id, (String) membership.get("role"));
    }
    assertThat(roles).containsExactlyInAnyOrderEntriesOf(Map.of(a, "HQ_ADMIN", b, "MEMBER"));
    assertThat(roles).doesNotContainKeys(ended, inactive, foreign);
    assertThat(authSnapshot()).isEqualTo(before);
  }

  @Test
  @DisplayName("会社切替後に業務一覧・詳細・更新で会社境界を越えられない")
  void isolatesTasksAcrossSelectedTenants() throws Exception {
    Session account = loginAnotherLocal(null);
    Long a = createTenant(account.userId());
    Long b = createTenant(account.userId());
    promote(account, a);
    promote(account, b);
    Session inA = select(account, a);
    Long taskA = createTaskByApi(inA, a, "tenant-A-task");
    Session inB = select(inA, b);
    Long taskB = createTaskByApi(inB, b, "tenant-B-task");
    assertTaskList(inB, b, taskB);
    assertTaskDetail(inB, b, taskB, "tenant-B-task");
    rejectUnchanged(businessGet(inB, tasks(a)), 403, "TASK_ACCESS_DENIED");
    rejectUnchanged(businessGet(inB, tasks(b) + "/" + taskA), 404, "TASK_NOT_FOUND");
    rejectUnchanged(taskPatch(inB, a, taskA), 403, "TASK_ACCESS_DENIED");
    rejectUnchanged(taskPatch(inB, b, taskA), 404, "TASK_NOT_FOUND");
    assertThat(
            jdbc.queryForObject(
                "SELECT title FROM tasks WHERE id = ? AND tenant_id = ?", String.class, taskA, a))
        .isEqualTo("tenant-A-task");
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM tasks WHERE id = ? AND tenant_id = ?", Long.class, taskA, a))
        .isZero();
    assertThat(taskCount(a)).isEqualTo(1L);
    assertThat(taskCount(b)).isEqualTo(1L);
    Session backInA = select(inB, a);
    assertTaskList(backInA, a, taskA);
    assertTaskDetail(backInA, a, taskA, "tenant-A-task");
    rejectUnchanged(businessGet(backInA, tasks(a) + "/" + taskB), 404, "TASK_NOT_FOUND");
  }

  @Test
  @DisplayName("会社切替後の割当一覧・詳細に別会社の割当を含めない")
  void isolatesAssignmentsAcrossSelectedTenants() throws Exception {
    Session account = loginAnotherLocal(null);
    Long a = createTenant(account.userId());
    Long b = createTenant(account.userId());
    promote(account, a);
    promote(account, b);
    Long assignmentA = createAssignmentFixture(account, a, "assignment-A");
    Long assignmentB = createAssignmentFixture(account, b, "assignment-B");
    Session inA = select(account, a);
    assertAssignment(inA, a, assignmentA, "assignment-A");
    rejectUnchanged(businessGet(inA, assignments(b)), 403, "TASK_ACCESS_DENIED");
    rejectUnchanged(businessGet(inA, assignments(a) + "/" + assignmentB), 404, "TASK_NOT_FOUND");
    Session inB = select(inA, b);
    assertAssignment(inB, b, assignmentB, "assignment-B");
    rejectUnchanged(businessGet(inB, assignments(a)), 403, "TASK_ACCESS_DENIED");
    rejectUnchanged(businessGet(inB, assignments(b) + "/" + assignmentA), 404, "TASK_NOT_FOUND");
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM task_assignments WHERE tenant_id = ?", Long.class, a))
        .isEqualTo(1L);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM task_assignments WHERE tenant_id = ?", Long.class, b))
        .isEqualTo(1L);
  }

  @Test
  @DisplayName("TENANT Scopeを取得しても本社管理者権限は付与されない")
  void tenantScopeDoesNotGrantHqAdminRole() throws Exception {
    Session account = loginAnotherLocal(null);
    Long tenant = createTenant(account.userId());
    Session member = select(account, tenant);
    assertMembership(member.userId(), tenant);
    rejectUnchanged(businessGet(member, tasks(tenant)), 403, "TASK_ACCESS_DENIED");
    rejectUnchanged(taskCreate(member, tenant, "blocked-role"), 403, "TASK_ACCESS_DENIED");
    mockMvc
        .perform(businessGet(member, assignments(tenant)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.totalElements").value(0));
    assertThat(taskCount(tenant)).isZero();
    // 同じJWTでもDBの現在の権限が使用される。
    promote(member, tenant);
    Long id = createTaskByApi(member, tenant, "allowed-role");
    assertTaskDetail(member, tenant, id, "allowed-role");
  }

  @Test
  @DisplayName("所属解除後は有効な旧JWTでも業務APIを拒否しACCOUNTに復帰できる")
  void rechecksLiveMembershipOnBusinessRequests() throws Exception {
    Session account = loginAnotherLocal(null);
    Long tenant = createTenant(account.userId());
    promote(account, tenant);
    Session selected = select(account, tenant);
    Long task = createTaskByApi(selected, tenant, "membership-ended");
    endMembership(account.userId(), tenant);
    rejectUnchanged(
        businessGet(selected, tasks(tenant) + "/" + task), 403, "ORG_MEMBERSHIP_REQUIRED");
    rejectUnchanged(businessGet(selected, assignments(tenant)), 403, "ORG_MEMBERSHIP_REQUIRED");
    Session cleared = clear(selected);
    assertMe(cleared);
    rejectUnchanged(businessGet(cleared, tasks(tenant)), 403, "SECURITY_ACCESS_DENIED");
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM tenant_memberships WHERE user_id = ? AND tenant_id = ?",
                String.class,
                account.userId(),
                tenant))
        .isEqualTo("INACTIVE");
    assertThat(taskCount(tenant)).isEqualTo(1L);
  }

  @Test
  @DisplayName("切替・解除・Logout後の既発行JWTは即時失効せず期限切れJWTは拒否される")
  void documentsExistingAccessTokenLifetimePolicy() throws Exception {
    Session account = loginAnotherLocal(null);
    Long a = createTenant(account.userId());
    Long b = createTenant(account.userId());
    promote(account, a);
    promote(account, b);
    Session oldA = select(account, a);
    Long task = createTaskByApi(oldA, a, "old-jwt-task");
    Session inB = select(oldA, b);
    assertTaskDetail(oldA, a, task, "old-jwt-task");
    rejectUnchanged(businessGet(oldA, tasks(b)), 403, "TASK_ACCESS_DENIED");
    Session cleared = clear(inB);
    rejectUnchanged(businessGet(cleared, tasks(a)), 403, "SECURITY_ACCESS_DENIED");
    assertTaskDetail(oldA, a, task, "old-jwt-task");
    mockMvc
        .perform(
            withCsrf(post("/api/auth/logout"), issueCsrf())
                .cookie(new Cookie(REFRESH_COOKIE, cleared.refresh())))
        .andExpect(status().isNoContent());
    assertThat(familyFields(familyKey(cleared.metadata().familyId()))[2]).isEqualTo("REVOKED");
    assertTaskDetail(oldA, a, task, "old-jwt-task");
    assertThat(jwtTokenProvider.verifyAccessToken(oldA.access()).expiresAt())
        .isEqualTo(oldA.verifiedAccess().expiresAt());
    // 実Encoderで過去の時刻に発行し、実Decoderと実Filterの期限検証を通す。
    Clock past = Clock.fixed(clock.instant().minus(Duration.ofHours(2)), java.time.ZoneOffset.UTC);
    JwtTokenProvider pastIssuer = new JwtTokenProvider(jwtEncoder, jwtDecoder, jwtProperties, past);
    var expired = pastIssuer.issueAccessToken(oldA.userId(), oldA.verifiedAccess().context());
    assertThat(expired.expiresAt()).isBefore(clock.instant().minus(jwtProperties.clockSkew()));
    rejectUnchanged(
        get(tasks(a) + "/" + task)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired.tokenValue()),
        401,
        "AUTH_ACCESS_TOKEN_INVALID");
    rejectUnchanged(
        withCsrf(post(REFRESH_URL), issueCsrf())
            .cookie(new Cookie(REFRESH_COOKIE, cleared.refresh())),
        401,
        "AUTH_REFRESH_TOKEN_INVALID");
  }

  @Test
  @DisplayName("切替後のRefreshで業務境界が維持され解除後はACCOUNTのままとなる")
  void preservesBusinessBoundaryAcrossRefreshAndClear() throws Exception {
    Session account = loginAnotherLocal(null);
    Long a = createTenant(account.userId());
    Long b = createTenant(account.userId());
    promote(account, a);
    promote(account, b);
    Session selected = select(account, a);
    Session switched = select(selected, b);
    Long task = createTaskByApi(switched, b, "refresh-boundary");
    Session refreshed = refresh(switched, TenantContext.tenant(b));
    assertTaskList(refreshed, b, task);
    rejectUnchanged(businessGet(refreshed, tasks(a)), 403, "TASK_ACCESS_DENIED");
    Session cleared = clear(refreshed);
    Session refreshedAccount = refresh(cleared, TenantContext.account());
    assertMe(refreshedAccount);
    rejectUnchanged(businessGet(refreshedAccount, tasks(b)), 403, "SECURITY_ACCESS_DENIED");
    rejectUnchanged(businessGet(refreshedAccount, assignments(b)), 403, "SECURITY_ACCESS_DENIED");
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM tenant_memberships WHERE user_id = ? AND status = 'ACTIVE'",
                Long.class,
                account.userId()))
        .isEqualTo(2L);
    assertThat(taskCount(b)).isEqualTo(1L);
  }

  private static String tasks(Long tenant) {
    return "/api/tenants/" + tenant + "/tasks";
  }

  private static String assignments(Long tenant) {
    return "/api/tenants/" + tenant + "/assignments";
  }

  private MockHttpServletRequestBuilder businessGet(Session session, String path) {
    return get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + session.access());
  }

  private MockHttpServletRequestBuilder taskCreate(Session session, Long tenant, String title)
      throws Exception {
    return withCsrf(post(tasks(tenant)), issueCsrf())
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.access())
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            "{\"title\":\""
                + title
                + "\",\"content\":\"fixture\",\"dueAt\":\""
                + java.time.LocalDateTime.now().plusDays(7).withNano(0)
                + "\"}");
  }

  private MockHttpServletRequestBuilder taskPatch(Session session, Long tenant, Long id)
      throws Exception {
    return withCsrf(patch(tasks(tenant) + "/" + id), issueCsrf())
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.access())
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"version\":0,\"title\":\"blocked-update\"}");
  }

  private Long createTaskByApi(Session session, Long tenant, String title) throws Exception {
    MvcResult result =
        mockMvc
            .perform(taskCreate(session, tenant, title))
            .andExpect(status().isCreated())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.title").value(title))
            .andExpect(jsonPath("$.status").value("DRAFT"))
            .andExpect(TenantContextDomainIntegrationTest::assertStateless)
            .andReturn();
    Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    Long taskId = id.longValue();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM tasks WHERE id = ? AND tenant_id = ? AND created_by = ?",
                Long.class,
                taskId,
                tenant,
                session.userId()))
        .isEqualTo(1L);
    return taskId;
  }

  private void assertTaskList(Session session, Long tenant, Long task) throws Exception {
    mockMvc
        .perform(businessGet(session, tasks(tenant)))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].id").value(org.hamcrest.Matchers.is(task), Long.class))
        .andExpect(TenantContextDomainIntegrationTest::assertStateless);
  }

  private void assertTaskDetail(Session session, Long tenant, Long id, String title)
      throws Exception {
    mockMvc
        .perform(businessGet(session, tasks(tenant) + "/" + id))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.id").value(org.hamcrest.Matchers.is(id), Long.class))
        .andExpect(jsonPath("$.title").value(title))
        .andExpect(TenantContextDomainIntegrationTest::assertStateless);
  }

  private void assertAssignment(Session session, Long tenant, Long id, String title)
      throws Exception {
    mockMvc
        .perform(businessGet(session, assignments(tenant)))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(org.hamcrest.Matchers.is(id), Long.class))
        .andExpect(jsonPath("$.items[0].title").value(title));
    mockMvc
        .perform(businessGet(session, assignments(tenant) + "/" + id))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(org.hamcrest.Matchers.is(id), Long.class))
        .andExpect(jsonPath("$.title").value(title))
        .andExpect(jsonPath("$.status").value("ASSIGNED"))
        .andExpect(TenantContextDomainIntegrationTest::assertStateless);
  }

  private void promote(Session session, Long tenant) {
    assertThat(
            jdbc.update(
                "UPDATE tenant_memberships SET role = 'HQ_ADMIN', updated_at = CURRENT_TIMESTAMP(6) WHERE user_id = ? AND tenant_id = ?",
                session.userId(),
                tenant))
        .isEqualTo(1);
  }

  private Long taskCount(Long tenant) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM tasks WHERE tenant_id = ?", Long.class, tenant);
  }

  private Long createAssignmentFixture(Session session, Long tenant, String title) {
    // 割当の境界に集中するため、Flywayの制約を満たす公開済み業務と店舗を直接準備する。
    String branchName = "context-branch-" + UUID.randomUUID();
    assertThat(
            jdbc.update(
                """
        INSERT INTO branches (tenant_id, name, status, created_at, updated_at)
        VALUES (?, ?, 'ACTIVE', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
                tenant,
                branchName))
        .isEqualTo(1);
    Long branch =
        jdbc.queryForObject(
            "SELECT id FROM branches WHERE tenant_id = ? AND name = ?",
            Long.class,
            tenant,
            branchName);
    assertThat(
            jdbc.update(
                """
        INSERT INTO tasks (tenant_id, created_by, title, content, due_at, status, published_at, created_at, updated_at, version)
        VALUES (?, ?, ?, 'fixture', DATE_ADD(CURRENT_TIMESTAMP(6), INTERVAL 7 DAY), 'PUBLISHED', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), 0)
        """,
                tenant,
                session.userId(),
                title))
        .isEqualTo(1);
    Long task =
        jdbc.queryForObject(
            "SELECT id FROM tasks WHERE tenant_id = ? AND title = ?", Long.class, tenant, title);
    assertThat(
            jdbc.update(
                """
        INSERT INTO task_assignments (tenant_id, task_id, branch_id, tenant_membership_id, assigned_by, status, assigned_at, created_at, updated_at, version)
        VALUES (?, ?, ?, NULL, ?, 'ASSIGNED', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), 0)
        """,
                tenant,
                task,
                branch,
                session.userId()))
        .isEqualTo(1);
    return jdbc.queryForObject(
        "SELECT id FROM task_assignments WHERE tenant_id = ? AND task_id = ? AND branch_id = ?",
        Long.class,
        tenant,
        task,
        branch);
  }

  // 初回ログインの検証を変更せず、別会員または同一会員の追加Sessionを発行する。
  private Session loginAnotherLocal(Session existing) throws Exception {
    String email =
        existing == null
            ? "context-domain-" + UUID.randomUUID() + "@example.com"
            : existing.email();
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
        .andExpect(TenantContextDomainIntegrationTest::assertStateless)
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
        .andExpect(TenantContextDomainIntegrationTest::assertStateless)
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
        .andExpect(TenantContextDomainIntegrationTest::assertStateless);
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
            .andExpect(TenantContextDomainIntegrationTest::assertStateless)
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
    String name = "context-domain-" + UUID.randomUUID();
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
