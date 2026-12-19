package com.sisa.domain.dashboard.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.dashboard.dto.DashboardBranchCount;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.config.JpaAuditingConfig;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@DataJpaTest
@Import(JpaAuditingConfig.class)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DashboardRepositoryIntegrationTest {

  @Container
  static final MySQLContainer mysql =
      new MySQLContainer(DockerImageName.parse("mysql:8.4"))
          .withDatabaseName("sisa_test")
          .withUsername("test")
          .withPassword("test");

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", mysql::getJdbcUrl);
    registry.add("spring.datasource.username", mysql::getUsername);
    registry.add("spring.datasource.password", mysql::getPassword);
    registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
  }

  @Autowired private DashboardRepository dashboardRepository;
  @Autowired private TaskRepository taskRepository;
  @Autowired private TaskAssignmentRepository taskAssignmentRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName("HQ_ADMIN은 활성 지점의 작업 배정 상태별 집계를 조회한다")
  void findBranchCountsForHqAdmin() {
    LocalDateTime now = LocalDateTime.now();

    jdbcTemplate.update(
        """
            INSERT INTO users
            (id, email, display_name, status, email_verified_at, created_at, updated_at)
            VALUES (1, 'dashboard-test@example.com', '대시보드 사용자',
                    'ACTIVE', ?, ?, ?)
            """,
        now,
        now,
        now);

    jdbcTemplate.update(
        """
            INSERT INTO tenants (id, name, created_at, updated_at)
            VALUES (1, '대시보드 테스트 회사', ?, ?)
            """,
        now,
        now);

    jdbcTemplate.update(
        """
            INSERT INTO tenant_memberships
            (id, tenant_id, user_id, role, status, joined_at, created_at, updated_at)
            VALUES (1, 1, 1, 'HQ_ADMIN', 'ACTIVE', ?, ?, ?)
            """,
        now,
        now,
        now);

    jdbcTemplate.update(
        """
            INSERT INTO branches
            (id, tenant_id, name, address, status, created_at, updated_at)
            VALUES (1, 1, '대시보드 테스트 지점', '서울', 'ACTIVE', ?, ?)
            """,
        now,
        now);

    jdbcTemplate.update(
        """
            INSERT INTO branch_memberships
            (id, tenant_id, branch_id, tenant_membership_id,
             role, status, assigned_at, unassigned_at, created_at, updated_at)
            VALUES (1, 1, 1, 1, 'MANAGER', 'ACTIVE', ?, NULL, ?, ?)
            """,
        now,
        now,
        now);

    saveAssignment(now, TaskAssignmentStatus.ASSIGNED);
    saveAssignment(now, TaskAssignmentStatus.IN_REVIEW);
    saveAssignment(now, TaskAssignmentStatus.APPROVED);
    saveAssignment(now, TaskAssignmentStatus.REJECTED);
    saveAssignment(now, TaskAssignmentStatus.CANCELLED);

    var result =
        dashboardRepository.findBranchCounts(1L, true, false, false, Set.of(-1L), Set.of(-1L), 1L);

    assertThat(result).hasSize(1);

    DashboardBranchCount count = result.get(0);
    assertThat(count.branchId()).isEqualTo(1L);
    assertThat(count.branchName()).isEqualTo("대시보드 테스트 지점");
    assertThat(count.totalCount()).isEqualTo(5L);
    assertThat(count.assignedCount()).isEqualTo(1L);
    assertThat(count.inReviewCount()).isEqualTo(1L);
    assertThat(count.approvedCount()).isEqualTo(1L);
    assertThat(count.rejectedCount()).isEqualTo(1L);
    assertThat(count.cancelledCount()).isEqualTo(1L);
  }

  private void saveAssignment(LocalDateTime now, TaskAssignmentStatus status) {
    Task task =
        taskRepository.saveAndFlush(Task.create(1L, 1L, "대시보드 작업", "상태 집계 테스트", now.plusDays(7)));

    TaskAssignment assignment = TaskAssignment.create(1L, task.getId(), 1L, 1L, 1L, now);
    assignment.changeStatus(status);
    taskAssignmentRepository.saveAndFlush(assignment);
  }

  @Test
  @DisplayName("HQ_ADMIN 집계는 선택 회사의 활성 지점만 포함하고 지점 ID 순으로 정렬한다")
  void hqAdminCountsOnlySelectedTenantActiveBranches() {
    ScopeFixture f = createScopeFixture();

    var result =
        dashboardRepository.findBranchCounts(
            f.tenantId(), true, false, false, Set.of(-1L), Set.of(-1L), f.hqMembershipId());

    assertThat(result)
        .extracting(DashboardBranchCount::branchId)
        .containsExactly(f.managedBranchId(), f.staffBranchId(), f.mixedManagedBranchId());
    assertCount(result.get(0), f.managedBranchId(), "管理支店", 3, 1, 1, 1, 0, 0);
    assertCount(result.get(1), f.staffBranchId(), "スタッフ支店", 5, 1, 1, 1, 1, 1);
    assertCount(result.get(2), f.mixedManagedBranchId(), "兼務管理支店", 2, 1, 0, 1, 0, 0);

    var otherTenant =
        dashboardRepository.findBranchCounts(
            f.otherTenantId(), true, false, false, Set.of(-1L), Set.of(-1L), f.hqMembershipId());
    assertThat(otherTenant).hasSize(1);
    assertCount(otherTenant.get(0), f.otherTenantBranchId(), "管理支店", 2, 1, 0, 1, 0, 0);
  }

  @Test
  @DisplayName("지점 매니저는 관리 지점의 모든 배정만 집계한다")
  void managerCountsOnlyManagedBranches() {
    ScopeFixture f = createScopeFixture();

    var result =
        dashboardRepository.findBranchCounts(
            f.tenantId(),
            false,
            true,
            false,
            Set.of(f.managedBranchId(), f.inactiveBranchId()),
            Set.of(-1L),
            f.managerMembershipId());

    assertThat(result).hasSize(1);
    assertCount(result.get(0), f.managedBranchId(), "管理支店", 3, 1, 1, 1, 0, 0);
  }

  @Test
  @DisplayName("STAFF는 소속 지점의 본인 배정과 공통 배정만 집계한다")
  void staffCountsOwnAndCommonAssignmentsOnly() {
    ScopeFixture f = createScopeFixture();

    var result =
        dashboardRepository.findBranchCounts(
            f.tenantId(),
            false,
            false,
            true,
            Set.of(-1L),
            Set.of(f.staffBranchId()),
            f.staffMembershipId());

    assertThat(result).hasSize(1);
    assertCount(result.get(0), f.staffBranchId(), "スタッフ支店", 3, 0, 0, 1, 1, 1);
  }

  @Test
  @DisplayName("매니저 겸 STAFF는 관리 지점 전체와 STAFF 지점의 본인·공통 배정을 함께 집계한다")
  void mixedRoleCountsBothScopesWithoutDuplicates() {
    ScopeFixture f = createScopeFixture();

    var result =
        dashboardRepository.findBranchCounts(
            f.tenantId(),
            false,
            true,
            true,
            Set.of(f.mixedManagedBranchId()),
            Set.of(f.staffBranchId()),
            f.mixedMembershipId());

    assertThat(result)
        .extracting(DashboardBranchCount::branchId)
        .containsExactly(f.staffBranchId(), f.mixedManagedBranchId());
    assertCount(result.get(0), f.staffBranchId(), "スタッフ支店", 2, 0, 1, 0, 0, 1);
    assertCount(result.get(1), f.mixedManagedBranchId(), "兼務管理支店", 2, 1, 0, 1, 0, 0);
  }

  @Test
  @DisplayName("허용된 지점이 없으면 빈 목록을 반환한다")
  void noPermittedBranchReturnsEmpty() {
    ScopeFixture f = createScopeFixture();

    var result =
        dashboardRepository.findBranchCounts(
            f.tenantId(), false, false, false, Set.of(-1L), Set.of(-1L), f.staffMembershipId());

    assertThat(result).isEmpty();
  }

  private void assertCount(
      DashboardBranchCount count,
      Long branchId,
      String branchName,
      long total,
      long assigned,
      long inReview,
      long approved,
      long rejected,
      long cancelled) {
    assertThat(count.branchId()).isEqualTo(branchId);
    assertThat(count.branchName()).isEqualTo(branchName);
    assertThat(count.totalCount()).isEqualTo(total);
    assertThat(count.assignedCount()).isEqualTo(assigned);
    assertThat(count.inReviewCount()).isEqualTo(inReview);
    assertThat(count.approvedCount()).isEqualTo(approved);
    assertThat(count.rejectedCount()).isEqualTo(rejected);
    assertThat(count.cancelledCount()).isEqualTo(cancelled);
  }

  private ScopeFixture createScopeFixture() {
    Long hqUser = insertUser();
    Long managerUser = insertUser();
    Long staffUser = insertUser();
    Long otherStaffUser = insertUser();
    Long mixedUser = insertUser();

    Long tenantId = insertTenant();
    Long hq = insertTenantMembership(tenantId, hqUser, "HQ_ADMIN");
    Long manager = insertTenantMembership(tenantId, managerUser, "MEMBER");
    Long staff = insertTenantMembership(tenantId, staffUser, "MEMBER");
    Long otherStaff = insertTenantMembership(tenantId, otherStaffUser, "MEMBER");
    Long mixed = insertTenantMembership(tenantId, mixedUser, "MEMBER");

    Long managedBranch = insertBranch(tenantId, "管理支店", "ACTIVE");
    Long staffBranch = insertBranch(tenantId, "スタッフ支店", "ACTIVE");
    Long inactiveBranch = insertBranch(tenantId, "閉鎖支店", "INACTIVE");
    Long mixedManagedBranch = insertBranch(tenantId, "兼務管理支店", "ACTIVE");

    insertBranchMembership(tenantId, managedBranch, manager, "MANAGER");
    insertBranchMembership(tenantId, inactiveBranch, manager, "MANAGER");
    insertBranchMembership(tenantId, staffBranch, staff, "STAFF");
    insertBranchMembership(tenantId, staffBranch, otherStaff, "STAFF");
    insertBranchMembership(tenantId, staffBranch, mixed, "STAFF");
    insertBranchMembership(tenantId, mixedManagedBranch, mixed, "MANAGER");

    insertAssignment(tenantId, managedBranch, manager, hqUser, "ASSIGNED");
    insertAssignment(tenantId, managedBranch, null, hqUser, "IN_REVIEW");
    insertAssignment(tenantId, managedBranch, manager, hqUser, "APPROVED");

    insertAssignment(tenantId, staffBranch, staff, hqUser, "APPROVED");
    insertAssignment(tenantId, staffBranch, staff, hqUser, "REJECTED");
    insertAssignment(tenantId, staffBranch, otherStaff, hqUser, "ASSIGNED");
    insertAssignment(tenantId, staffBranch, null, hqUser, "CANCELLED");
    insertAssignment(tenantId, staffBranch, mixed, hqUser, "IN_REVIEW");

    insertAssignment(tenantId, inactiveBranch, manager, hqUser, "ASSIGNED");

    insertAssignment(tenantId, mixedManagedBranch, null, hqUser, "ASSIGNED");
    insertAssignment(tenantId, mixedManagedBranch, mixed, hqUser, "APPROVED");

    // The same HQ user also belongs to another company with a same-named branch.
    Long otherTenantId = insertTenant();
    insertTenantMembership(otherTenantId, hqUser, "HQ_ADMIN");
    Long otherBranch = insertBranch(otherTenantId, "管理支店", "ACTIVE");
    insertAssignment(otherTenantId, otherBranch, null, hqUser, "ASSIGNED");
    insertAssignment(otherTenantId, otherBranch, null, hqUser, "APPROVED");

    return new ScopeFixture(
        tenantId,
        otherTenantId,
        hq,
        manager,
        staff,
        mixed,
        managedBranch,
        staffBranch,
        inactiveBranch,
        mixedManagedBranch,
        otherBranch);
  }

  private Long insertUser() {
    jdbcTemplate.update(
        """
        INSERT INTO users
          (email, display_name, status, email_verified_at, created_at, updated_at)
        VALUES (?, 'ダッシュボード', 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        UUID.randomUUID() + "@example.com");
    return lastId();
  }

  private Long insertTenant() {
    jdbcTemplate.update(
        """
        INSERT INTO tenants (name, created_at, updated_at)
        VALUES (?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        "dashboard-" + UUID.randomUUID());
    return lastId();
  }

  private Long insertTenantMembership(Long tenantId, Long userId, String role) {
    jdbcTemplate.update(
        """
        INSERT INTO tenant_memberships
          (tenant_id, user_id, role, joined_at, created_at, updated_at)
        VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId,
        role);
    return lastId();
  }

  private Long insertBranch(Long tenantId, String name, String status) {
    jdbcTemplate.update(
        """
        INSERT INTO branches (tenant_id, name, status, created_at, updated_at)
        VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        name,
        status);
    return lastId();
  }

  private void insertBranchMembership(
      Long tenantId, Long branchId, Long tenantMembershipId, String role) {
    jdbcTemplate.update(
        """
        INSERT INTO branch_memberships
          (tenant_id, branch_id, tenant_membership_id, role, assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        branchId,
        tenantMembershipId,
        role);
  }

  private void insertAssignment(
      Long tenantId, Long branchId, Long tenantMembershipId, Long assignedBy, String status) {
    jdbcTemplate.update(
        """
        INSERT INTO tasks (tenant_id, created_by, title, status, created_at, updated_at)
        VALUES (?, ?, 'ダッシュボード集計', 'PUBLISHED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        assignedBy);
    Long taskId = lastId();
    jdbcTemplate.update(
        """
        INSERT INTO task_assignments
          (tenant_id, task_id, branch_id, tenant_membership_id, assigned_by, status,
           assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        taskId,
        branchId,
        tenantMembershipId,
        assignedBy,
        status);
  }

  private Long lastId() {
    return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
  }

  private record ScopeFixture(
      Long tenantId,
      Long otherTenantId,
      Long hqMembershipId,
      Long managerMembershipId,
      Long staffMembershipId,
      Long mixedMembershipId,
      Long managedBranchId,
      Long staffBranchId,
      Long inactiveBranchId,
      Long mixedManagedBranchId,
      Long otherTenantBranchId) {}
}
