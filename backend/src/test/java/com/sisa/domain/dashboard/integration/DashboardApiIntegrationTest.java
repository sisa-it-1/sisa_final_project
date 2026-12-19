package com.sisa.domain.dashboard.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Real HTTP integration for the dashboard API. Fixtures are committed through JDBC (no test
 * transaction) so that authorization after membership or user changes reads committed state; each
 * test removes only the rows it created.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class DashboardApiIntegrationTest {

  private static final String URL = "/api/tenants/{tenantId}/dashboard";

  @Autowired private MockMvc mockMvc;
  @Autowired private JwtTokenProvider jwtTokenProvider;
  @Autowired private JwtEncoder encoder;
  @Autowired private JwtDecoder decoder;
  @Autowired private JwtProperties properties;
  @Autowired private JdbcTemplate jdbc;

  private final List<Long> tenantIds = new ArrayList<>();
  private final List<Long> userIds = new ArrayList<>();

  private Long tenantId;
  private Long otherTenantId;
  private Long hqUser;
  private Long managerUser;
  private Long staffUser;
  private Long mixedUser;
  private Long noBranchUser;
  private Long outsiderUser;
  private Long managedBranch;
  private Long staffBranch;
  private Long mixedManagedBranch;

  @BeforeEach
  void setUp() {
    hqUser = insertUser();
    managerUser = insertUser();
    staffUser = insertUser();
    Long otherStaffUser = insertUser();
    mixedUser = insertUser();
    noBranchUser = insertUser();
    outsiderUser = insertUser();

    tenantId = insertTenant();
    insertTenantMembership(tenantId, hqUser, "HQ_ADMIN");
    Long manager = insertTenantMembership(tenantId, managerUser, "MEMBER");
    Long staff = insertTenantMembership(tenantId, staffUser, "MEMBER");
    Long otherStaff = insertTenantMembership(tenantId, otherStaffUser, "MEMBER");
    Long mixed = insertTenantMembership(tenantId, mixedUser, "MEMBER");
    insertTenantMembership(tenantId, noBranchUser, "MEMBER");

    managedBranch = insertBranch(tenantId, "東京支店", "ACTIVE");
    staffBranch = insertBranch(tenantId, "大阪支店", "ACTIVE");
    Long inactiveBranch = insertBranch(tenantId, "閉鎖支店", "INACTIVE");
    mixedManagedBranch = insertBranch(tenantId, "名古屋支店", "ACTIVE");

    insertBranchMembership(tenantId, managedBranch, manager, "MANAGER");
    insertBranchMembership(tenantId, staffBranch, staff, "STAFF");
    insertBranchMembership(tenantId, staffBranch, otherStaff, "STAFF");
    insertBranchMembership(tenantId, staffBranch, mixed, "STAFF");
    insertBranchMembership(tenantId, mixedManagedBranch, mixed, "MANAGER");
    insertBranchMembership(tenantId, inactiveBranch, manager, "MANAGER");

    insertAssignment(tenantId, managedBranch, manager, hqUser, "ASSIGNED");
    insertAssignment(tenantId, managedBranch, null, hqUser, "IN_REVIEW");
    insertAssignment(tenantId, managedBranch, manager, hqUser, "APPROVED");
    insertAssignment(tenantId, managedBranch, null, hqUser, "REJECTED");
    insertAssignment(tenantId, managedBranch, null, hqUser, "CANCELLED");

    insertAssignment(tenantId, staffBranch, staff, hqUser, "APPROVED");
    insertAssignment(tenantId, staffBranch, staff, hqUser, "REJECTED");
    insertAssignment(tenantId, staffBranch, otherStaff, hqUser, "ASSIGNED");
    insertAssignment(tenantId, staffBranch, null, hqUser, "CANCELLED");
    insertAssignment(tenantId, staffBranch, mixed, hqUser, "IN_REVIEW");

    insertAssignment(tenantId, inactiveBranch, manager, hqUser, "ASSIGNED");

    insertAssignment(tenantId, mixedManagedBranch, null, hqUser, "ASSIGNED");
    insertAssignment(tenantId, mixedManagedBranch, mixed, hqUser, "APPROVED");

    // The HQ user and the manager also belong to another company.
    otherTenantId = insertTenant();
    insertTenantMembership(otherTenantId, hqUser, "HQ_ADMIN");
    insertTenantMembership(otherTenantId, managerUser, "HQ_ADMIN");
    Long otherBranch = insertBranch(otherTenantId, "他社支店", "ACTIVE");
    insertAssignment(otherTenantId, otherBranch, null, hqUser, "APPROVED");

    Long outsiderTenant = insertTenant();
    insertTenantMembership(outsiderTenant, outsiderUser, "HQ_ADMIN");
  }

  @AfterEach
  void cleanUp() {
    for (Long id : tenantIds) {
      jdbc.update("DELETE FROM task_assignments WHERE tenant_id = ?", id);
      jdbc.update("DELETE FROM tasks WHERE tenant_id = ?", id);
      jdbc.update("DELETE FROM branch_memberships WHERE tenant_id = ?", id);
      jdbc.update("DELETE FROM branches WHERE tenant_id = ?", id);
      jdbc.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", id);
      jdbc.update("DELETE FROM tenants WHERE id = ?", id);
    }
    for (Long id : userIds) {
      jdbc.update("DELETE FROM users WHERE id = ?", id);
    }
  }

  @Test
  @DisplayName("HQ_ADMIN은 선택 회사의 활성 지점 집계를 정확한 JSON과 no-store로 받는다")
  void hqAdminGetsAllActiveBranches() throws Exception {
    dashboard(tenantToken(hqUser, tenantId), tenantId)
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.branches", hasSize(3)))
        .andExpect(jsonPath("$.branches[0].branchId").value(managedBranch))
        .andExpect(jsonPath("$.branches[0].branchName").value("東京支店"))
        .andExpect(jsonPath("$.branches[0].totalCount").value(5))
        .andExpect(jsonPath("$.branches[0].assignedCount").value(1))
        .andExpect(jsonPath("$.branches[0].inReviewCount").value(1))
        .andExpect(jsonPath("$.branches[0].approvedCount").value(1))
        .andExpect(jsonPath("$.branches[0].rejectedCount").value(1))
        .andExpect(jsonPath("$.branches[0].cancelledCount").value(1))
        .andExpect(jsonPath("$.branches[0].completionRate").value(25.00))
        .andExpect(jsonPath("$.branches[0].completionRate").isNumber())
        .andExpect(jsonPath("$.branches[0].branchId").isNumber())
        .andExpect(jsonPath("$.branches[1].branchId").value(staffBranch))
        .andExpect(jsonPath("$.branches[1].totalCount").value(5))
        .andExpect(jsonPath("$.branches[1].completionRate").value(25.00))
        .andExpect(jsonPath("$.branches[2].branchId").value(mixedManagedBranch))
        .andExpect(jsonPath("$.branches[2].completionRate").value(50.00))
        .andExpect(jsonPath("$.branches[*].branchName").value(not(hasItem("他社支店"))))
        .andExpect(jsonPath("$.branches[*].branchName").value(not(hasItem("閉鎖支店"))))
        .andExpect(jsonPath("$.tenantId").doesNotExist())
        .andExpect(jsonPath("$.branches[0].tenantId").doesNotExist())
        .andExpect(jsonPath("$.branches[0].tenantMembershipId").doesNotExist())
        .andExpect(jsonPath("$.branches[0].userId").doesNotExist());
  }

  @Test
  @DisplayName("같은 사용자가 다른 회사를 선택하면 그 회사 지점만 보인다")
  void sameUserSeesOnlySelectedTenant() throws Exception {
    dashboard(tenantToken(hqUser, otherTenantId), otherTenantId)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.branches", hasSize(1)))
        .andExpect(jsonPath("$.branches[0].branchName").value("他社支店"))
        .andExpect(jsonPath("$.branches[0].completionRate").value(100.00));
  }

  @Test
  @DisplayName("지점 매니저는 활성 관리 지점만 받는다")
  void managerGetsOnlyManagedBranch() throws Exception {
    dashboard(tenantToken(managerUser, tenantId), tenantId)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.branches", hasSize(1)))
        .andExpect(jsonPath("$.branches[0].branchId").value(managedBranch))
        .andExpect(jsonPath("$.branches[0].totalCount").value(5));
  }

  @Test
  @DisplayName("STAFF는 본인 배정과 공통 배정만 집계된다")
  void staffGetsOwnAndCommonOnly() throws Exception {
    dashboard(tenantToken(staffUser, tenantId), tenantId)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.branches", hasSize(1)))
        .andExpect(jsonPath("$.branches[0].branchId").value(staffBranch))
        .andExpect(jsonPath("$.branches[0].totalCount").value(3))
        .andExpect(jsonPath("$.branches[0].assignedCount").value(0))
        .andExpect(jsonPath("$.branches[0].approvedCount").value(1))
        .andExpect(jsonPath("$.branches[0].rejectedCount").value(1))
        .andExpect(jsonPath("$.branches[0].cancelledCount").value(1))
        .andExpect(jsonPath("$.branches[0].completionRate").value(50.00));
  }

  @Test
  @DisplayName("매니저 겸 STAFF는 관리 지점 전체와 STAFF 지점의 본인·공통 배정을 모두 받는다")
  void mixedRoleGetsBothScopes() throws Exception {
    dashboard(tenantToken(mixedUser, tenantId), tenantId)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.branches", hasSize(2)))
        .andExpect(jsonPath("$.branches[0].branchId").value(staffBranch))
        .andExpect(jsonPath("$.branches[0].totalCount").value(2))
        .andExpect(jsonPath("$.branches[0].inReviewCount").value(1))
        .andExpect(jsonPath("$.branches[0].cancelledCount").value(1))
        .andExpect(jsonPath("$.branches[0].completionRate").value(0.00))
        .andExpect(jsonPath("$.branches[1].branchId").value(mixedManagedBranch))
        .andExpect(jsonPath("$.branches[1].totalCount").value(2))
        .andExpect(jsonPath("$.branches[1].completionRate").value(50.00));
  }

  @Test
  @DisplayName("소속 지점이 없는 구성원은 빈 배열을 받는다")
  void memberWithoutBranchGetsEmptyArray() throws Exception {
    dashboard(tenantToken(noBranchUser, tenantId), tenantId)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.branches").isArray())
        .andExpect(jsonPath("$.branches", hasSize(0)));
  }

  @Test
  @DisplayName("지점 소속이 해제되면 해당 지점은 더 이상 보이지 않는다")
  void deactivatedBranchMembershipRemovesVisibility() throws Exception {
    String token = tenantToken(managerUser, tenantId);
    dashboard(token, tenantId).andExpect(jsonPath("$.branches", hasSize(1)));

    assertThat(
            jdbc.update(
                """
                UPDATE branch_memberships bm
                JOIN tenant_memberships tm ON tm.id = bm.tenant_membership_id
                SET bm.status = 'INACTIVE', bm.unassigned_at = UTC_TIMESTAMP(6)
                WHERE tm.tenant_id = ? AND tm.user_id = ? AND bm.branch_id = ?
                """,
                tenantId,
                managerUser,
                managedBranch))
        .isEqualTo(1);

    dashboard(token, tenantId)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.branches", hasSize(0)));
  }

  @Test
  @DisplayName("인증이 없거나 잘못된 JWT는 401이다")
  void rejectsMissingOrInvalidJwt() throws Exception {
    mockMvc
        .perform(get(URL, tenantId))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
    dashboard("not-a-jwt", tenantId).andExpect(status().isUnauthorized());

    String[] parts = tenantToken(hqUser, tenantId).split("\\.");
    byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
    signature[0] ^= 1;
    parts[2] = Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
    dashboard(String.join(".", parts), tenantId).andExpect(status().isUnauthorized());

    dashboard(expiredToken(hqUser, tenantId), tenantId).andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("ACCOUNT 스코프 토큰은 403이다")
  void rejectsAccountScope() throws Exception {
    String token =
        jwtTokenProvider
            .issueAccessToken(
                hqUser, new AccessTokenContext(TenantContext.account(), UUID.randomUUID()))
            .tokenValue();

    dashboard(token, tenantId).andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("선택 회사와 경로 회사가 다르면 두 회사 모두의 구성원이어도 403이다")
  void rejectsTenantMismatch() throws Exception {
    dashboard(tenantToken(hqUser, otherTenantId), tenantId)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"))
        .andExpect(jsonPath("$.branches").doesNotExist());

    dashboard(tenantToken(outsiderUser, tenantIds.get(2)), tenantId)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));
  }

  @Test
  @DisplayName("토큰 발급 후 회사 멤버십이 비활성화되면 ORG_MEMBERSHIP_REQUIRED로 거부한다")
  void rejectsAfterMembershipDeactivation() throws Exception {
    String token = tenantToken(hqUser, tenantId);
    dashboard(token, tenantId).andExpect(status().isOk());

    assertThat(
            jdbc.update(
                """
                UPDATE tenant_memberships
                SET status = 'INACTIVE', ended_at = UTC_TIMESTAMP(6)
                WHERE tenant_id = ? AND user_id = ?
                """,
                tenantId,
                hqUser))
        .isEqualTo(1);

    dashboard(token, tenantId)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_MEMBERSHIP_REQUIRED"));
  }

  @Test
  @DisplayName("토큰 발급 후 회사가 비활성화되면 ORG_NOT_FOUND로 거부한다")
  void rejectsAfterTenantDeactivation() throws Exception {
    String token = tenantToken(hqUser, tenantId);
    dashboard(token, tenantId).andExpect(status().isOk());

    assertThat(jdbc.update("UPDATE tenants SET status = 'INACTIVE' WHERE id = ?", tenantId))
        .isEqualTo(1);

    dashboard(token, tenantId)
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }

  @Test
  @DisplayName("토큰 발급 후 사용자가 정지되면 401이다")
  void rejectsAfterUserSuspension() throws Exception {
    String token = tenantToken(hqUser, tenantId);
    dashboard(token, tenantId).andExpect(status().isOk());

    assertThat(jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", hqUser))
        .isEqualTo(1);

    dashboard(token, tenantId).andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("숫자가 아니거나 양수가 아닌 경로 ID는 500 없이 기존 계약대로 거부한다")
  void rejectsInvalidPathTenantId() throws Exception {
    mockMvc
        .perform(
            get("/api/tenants/abc/dashboard")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantToken(hqUser, tenantId)))
        .andExpect(status().isBadRequest());

    dashboard(tenantToken(hqUser, tenantId), 0L)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));
  }

  private ResultActions dashboard(String token, Long pathTenantId) throws Exception {
    return mockMvc.perform(
        get(URL, pathTenantId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
  }

  private String tenantToken(Long userId, Long selectedTenantId) {
    return jwtTokenProvider
        .issueAccessToken(
            userId,
            new AccessTokenContext(TenantContext.tenant(selectedTenantId), UUID.randomUUID()))
        .tokenValue();
  }

  private String expiredToken(Long userId, Long selectedTenantId) {
    Instant past = Instant.now().minus(properties.accessTokenTtl()).minusSeconds(3600);
    JwtTokenProvider provider =
        new JwtTokenProvider(encoder, decoder, properties, Clock.fixed(past, ZoneOffset.UTC));
    return provider
        .issueAccessToken(
            userId,
            new AccessTokenContext(TenantContext.tenant(selectedTenantId), UUID.randomUUID()))
        .tokenValue();
  }

  private Long insertUser() {
    Long id =
        insert(
            """
        INSERT INTO users
          (email, display_name, status, email_verified_at, created_at, updated_at)
        VALUES (?, 'ダッシュボード', 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
            UUID.randomUUID() + "@example.com");
    userIds.add(id);
    return id;
  }

  private Long insertTenant() {
    Long id =
        insert(
            """
        INSERT INTO tenants (name, created_at, updated_at)
        VALUES (?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
            "dashboard-" + UUID.randomUUID());
    tenantIds.add(id);
    return id;
  }

  private Long insertTenantMembership(Long tenant, Long userId, String role) {
    return insert(
        """
        INSERT INTO tenant_memberships
          (tenant_id, user_id, role, joined_at, created_at, updated_at)
        VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenant,
        userId,
        role);
  }

  private Long insertBranch(Long tenant, String name, String status) {
    return insert(
        """
        INSERT INTO branches (tenant_id, name, status, created_at, updated_at)
        VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenant,
        name,
        status);
  }

  private void insertBranchMembership(Long tenant, Long branchId, Long membershipId, String role) {
    jdbc.update(
        """
        INSERT INTO branch_memberships
          (tenant_id, branch_id, tenant_membership_id, role, assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenant,
        branchId,
        membershipId,
        role);
  }

  private void insertAssignment(
      Long tenant, Long branchId, Long membershipId, Long assignedBy, String status) {
    Long taskId =
        insert(
            """
        INSERT INTO tasks (tenant_id, created_by, title, status, created_at, updated_at)
        VALUES (?, ?, 'ダッシュボード', 'PUBLISHED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
            tenant,
            assignedBy);
    jdbc.update(
        """
        INSERT INTO task_assignments
          (tenant_id, task_id, branch_id, tenant_membership_id, assigned_by, status,
           assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenant,
        taskId,
        branchId,
        membershipId,
        assignedBy,
        status);
  }

  private Long insert(String sql, Object... args) {
    // Each autocommit statement may use another pooled connection, so read the generated key
    // from the same statement instead of LAST_INSERT_ID().
    GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
    jdbc.update(
        connection -> {
          PreparedStatement statement =
              connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
          for (int i = 0; i < args.length; i++) {
            statement.setObject(i + 1, args[i]);
          }
          return statement;
        },
        keyHolder);
    return keyHolder.getKey().longValue();
  }
}
