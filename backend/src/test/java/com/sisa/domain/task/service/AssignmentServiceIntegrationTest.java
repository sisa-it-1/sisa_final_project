package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.service.MembershipAccessService;
import com.sisa.domain.task.dto.AssigneeUpdateRequest;
import com.sisa.domain.task.dto.AssigneeUpdateResponse;
import com.sisa.domain.task.dto.AssignmentDetailResponse;
import com.sisa.domain.task.dto.AssignmentListResponse;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.config.JpaAuditingConfig;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.LocalDateTime;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@DataJpaTest
@Import({
  JpaAuditingConfig.class,
  MembershipAccessService.class,
  AssignmentActorResolver.class,
  AssignmentService.class
})
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AssignmentServiceIntegrationTest {

  @Container
  static final MySQLContainer mysql =
      new MySQLContainer(DockerImageName.parse("mysql:8.4"))
          .withDatabaseName("sisa_assignment_test")
          .withUsername("test")
          .withPassword("test");

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", mysql::getJdbcUrl);
    registry.add("spring.datasource.username", mysql::getUsername);
    registry.add("spring.datasource.password", mysql::getPassword);
    registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
  }

  @Autowired private AssignmentService assignmentService;

  @MockitoBean private NotificationCreationService notificationCreationService;

  @Autowired private AssignmentActorResolver assignmentActorResolver;

  @Autowired private TaskRepository taskRepository;

  @Autowired private TaskAssignmentRepository taskAssignmentRepository;

  @Autowired private JdbcTemplate jdbcTemplate;

  private Task savedTask;

  private TaskAssignment savedAssignment;

  private AssignmentActor hqActor;

  @BeforeEach
  void setUp() {
    deleteTestData();
    insertTestData();

    LocalDateTime now = LocalDateTime.now();

    savedTask = Task.create(1L, 1L, "담당자 변경 테스트", "T06 통합 테스트", now.plusDays(7));
    savedTask.publish(now);
    savedTask = taskRepository.saveAndFlush(savedTask);

    savedAssignment =
        taskAssignmentRepository.saveAndFlush(
            TaskAssignment.create(1L, savedTask.getId(), 101L, null, 1L, now));

    hqActor = new AssignmentActor(1L, 1L, 1L, TaskRole.HQ_ADMIN, Set.of());
  }

  @Test
  @DisplayName("정상적으로 담당자를 변경한다")
  void changeAssigneeSuccessfully() {
    AssigneeUpdateRequest request = request(2L, 0L);

    AssigneeUpdateResponse response =
        assignmentService.changeAssignee(hqActor, savedAssignment.getId(), request);

    TaskAssignment updated =
        taskAssignmentRepository.findByTenantIdAndId(1L, savedAssignment.getId()).orElseThrow();

    assertThat(response.id()).isEqualTo(savedAssignment.getId());
    assertThat(response.taskId()).isEqualTo(savedTask.getId());
    assertThat(response.branchId()).isEqualTo(101L);
    assertThat(response.assigneeMembershipId()).isEqualTo(2L);
    assertThat(response.status()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
    assertThat(response.version()).isEqualTo(1L);

    assertThat(updated.getTenantMembershipId()).isEqualTo(2L);
    assertThat(updated.getAssignedBy()).isEqualTo(1L);
  }

  @Test
  void changeAssigneeToNullSuccessfully() {
    savedAssignment.changeAssignee(2L);
    savedAssignment = taskAssignmentRepository.saveAndFlush(savedAssignment);

    Long currentVersion = savedAssignment.getVersion();

    AssigneeUpdateRequest request = request(null, currentVersion);

    AssigneeUpdateResponse response =
        assignmentService.changeAssignee(hqActor, savedAssignment.getId(), request);

    assertThat(response.assigneeMembershipId()).isNull();
    assertThat(response.version()).isEqualTo(currentVersion + 1);
  }

  @Test
  @DisplayName("다른 테넌트의 멤버십은 담당자로 지정할 수 없다")
  void changeAssigneeFailsForAnotherTenant() {
    AssigneeUpdateRequest request = request(4L, 0L);

    assertChangeDenied(hqActor, request, TaskErrorCode.TASK_ACCESS_DENIED);
  }

  @Test
  @DisplayName("비활성 멤버십은 담당자로 지정할 수 없다")
  void changeAssigneeFailsForInactiveMembership() {
    AssigneeUpdateRequest request = request(3L, 0L);

    assertChangeDenied(hqActor, request, TaskErrorCode.TASK_ACCESS_DENIED);
  }

  @Test
  @DisplayName("다른 지점에만 소속된 멤버십은 담당자로 지정할 수 없다")
  void changeAssigneeFailsForDifferentBranch() {
    AssigneeUpdateRequest request = request(5L, 0L);

    assertChangeDenied(hqActor, request, TaskErrorCode.TASK_ACCESS_DENIED);
  }

  @Test
  @DisplayName("ASSIGNED 상태가 아닌 배정은 담당자를 변경할 수 없다")
  void changeAssigneeFailsWhenAssignmentIsNotAssigned() {
    savedAssignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);
    taskAssignmentRepository.saveAndFlush(savedAssignment);

    AssigneeUpdateRequest request = request(2L, 0L);

    assertChangeDenied(hqActor, request, TaskErrorCode.TASK_INVALID_STATUS);
  }

  @Test
  @DisplayName("버전이 일치하지 않으면 담당자를 변경할 수 없다")
  void changeAssigneeFailsWhenVersionDoesNotMatch() {
    AssigneeUpdateRequest request = request(2L, 99L);

    assertChangeDenied(hqActor, request, TaskErrorCode.TASK_VERSION_CONFLICT);
  }

  @Test
  @DisplayName("담당자 필드가 누락되면 변경할 수 없다")
  void changeAssigneeFailsWhenAssigneeFieldIsMissing() {
    AssigneeUpdateRequest request = new AssigneeUpdateRequest();
    request.setVersion(0L);

    assertChangeDenied(hqActor, request, TaskErrorCode.TASK_ACCESS_DENIED);
  }

  @Test
  @DisplayName("STAFF는 담당자를 변경할 수 없다")
  void changeAssigneeFailsForStaff() {
    AssignmentActor staffActor = new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of());

    AssigneeUpdateRequest request = request(2L, 0L);

    assertThatThrownBy(
            () -> assignmentService.changeAssignee(staffActor, savedAssignment.getId(), request))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("관리하지 않는 지점의 담당자는 변경할 수 없다")
  void changeAssigneeFailsForUnmanagedBranch() {
    AssignmentActor managerActor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.BRANCH_MANAGER, Set.of(102L));

    AssigneeUpdateRequest request = request(2L, 0L);

    assertThatThrownBy(
            () -> assignmentService.changeAssignee(managerActor, savedAssignment.getId(), request))
        .isInstanceOf(BusinessException.class);
  }

  // T06: 배정 목록 조회 테스트

  @Test
  @DisplayName("본사 관리자는 모든 지점의 배정을 조회할 수 있다")
  void getListForHqAdmin() {
    createAssignment(102L, 5L);

    AssignmentListResponse response = assignmentService.getList(hqActor, null, null, null, 0, 20);

    assertThat(response.items()).hasSize(2);
    assertThat(response.totalElements()).isEqualTo(2);
    assertThat(response.page()).isZero();
    assertThat(response.size()).isEqualTo(20);
  }

  @Test
  @DisplayName("지점 관리자는 자신이 관리하는 지점의 배정만 조회할 수 있다")
  void getListForBranchManager() {
    createAssignment(102L, 5L);

    AssignmentActor managerActor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.BRANCH_MANAGER, Set.of(102L), Set.of(101L, 102L));

    AssignmentListResponse response =
        assignmentService.getList(managerActor, null, null, null, 0, 20);

    assertThat(response.items()).hasSize(1);
    assertThat(response.items()).allSatisfy(item -> assertThat(item.branchId()).isEqualTo(102L));
  }

  @Test
  @DisplayName("직원은 본인 담당 및 지점 공통 배정만 조회할 수 있다")
  void getListForStaff() {
    // 기존 savedAssignment: branch 101의 지점 공통 배정
    // branch 102: 직원 본인 담당 배정
    createAssignment(102L, 2L);

    // branch 102: 다른 직원 담당 배정은 조회되지 않아야 한다.
    // 동일 지점에 중복 배정을 만들 수 없으므로 위 배정과 별도 생성하지 않는다.

    AssignmentActor staffActor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L, 102L));

    AssignmentListResponse response =
        assignmentService.getList(staffActor, null, null, null, 0, 20);

    assertThat(response.items()).hasSize(2);
    assertThat(response.items()).extracting(item -> item.branchId()).containsOnly(101L, 102L);
  }

  @Test
  @DisplayName("지점, 상태, 업무 ID 필터로 배정을 조회할 수 있다")
  void getListWithFilters() {
    AssignmentListResponse response =
        assignmentService.getList(
            hqActor, 101L, TaskAssignmentStatus.ASSIGNED, savedTask.getId(), 0, 20);

    assertThat(response.items()).hasSize(1);
    assertThat(response.items().get(0).branchId()).isEqualTo(101L);
    assertThat(response.items().get(0).taskId()).isEqualTo(savedTask.getId());
  }

  @Test
  @DisplayName("본사 관리자는 배정 상세 정보를 조회할 수 있다")
  void getDetailForHqAdmin() {
    AssignmentDetailResponse response =
        assignmentService.getDetail(hqActor, savedAssignment.getId());

    assertThat(response.id()).isEqualTo(savedAssignment.getId());
    assertThat(response.taskId()).isEqualTo(savedTask.getId());
    assertThat(response.branchId()).isEqualTo(101L);
    assertThat(response.title()).isEqualTo("담당자 변경 테스트");
    assertThat(response.content()).isEqualTo("T06 통합 테스트");
    assertThat(response.status()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
    assertThat(response.canSubmit()).isFalse();

    // version은 배정의 버전, taskVersion은 제목·본문의 원본인 업무의 버전이다.
    assertThat(response.version())
        .isEqualTo(
            taskAssignmentRepository.findById(savedAssignment.getId()).orElseThrow().getVersion());
    assertThat(response.taskVersion())
        .isEqualTo(taskRepository.findById(savedTask.getId()).orElseThrow().getVersion());
  }

  @Test
  @DisplayName("지점 관리자는 관리 지점의 배정 상세 정보를 조회할 수 있다")
  void getDetailForBranchManager() {
    TaskAssignment assignment = createAssignment(102L, 5L);

    AssignmentActor managerActor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.BRANCH_MANAGER, Set.of(102L), Set.of(101L, 102L));

    AssignmentDetailResponse response =
        assignmentService.getDetail(managerActor, assignment.getId());

    assertThat(response.id()).isEqualTo(assignment.getId());
    assertThat(response.branchId()).isEqualTo(102L);
  }

  @Test
  @DisplayName("직원은 본인 담당 또는 지점 공통 배정의 상세 정보를 조회할 수 있다")
  void getDetailForStaff() {
    AssignmentActor staffActor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L, 102L));

    AssignmentDetailResponse response =
        assignmentService.getDetail(staffActor, savedAssignment.getId());

    assertThat(response.id()).isEqualTo(savedAssignment.getId());
    assertThat(response.branchId()).isEqualTo(101L);
  }

  @Test
  @DisplayName("관리하지 않는 지점의 배정 상세 조회는 거부한다")
  void getDetailFailsForUnmanagedBranch() {
    AssignmentActor managerActor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.BRANCH_MANAGER, Set.of(102L), Set.of(101L, 102L));

    assertThatThrownBy(() -> assignmentService.getDetail(managerActor, savedAssignment.getId()))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("다른 테넌트의 배정 상세 조회는 찾을 수 없음으로 처리한다")
  void getDetailFailsForAnotherTenant() {
    Task otherTenantTask =
        taskRepository.saveAndFlush(
            Task.create(2L, 4L, "다른 테넌트 업무", "다른 테넌트 테스트", LocalDateTime.now().plusDays(7)));

    TaskAssignment otherTenantAssignment =
        taskAssignmentRepository.saveAndFlush(
            TaskAssignment.create(2L, otherTenantTask.getId(), 201L, 4L, 4L, LocalDateTime.now()));

    assertThatThrownBy(() -> assignmentService.getDetail(hqActor, otherTenantAssignment.getId()))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("게시된 업무의 지점 공통 배정은 제출할 수 있다")
  void getDetailCanSubmitForPublishedTask() {
    // setUp()에서 생성한 기존 지점 공통 배정을 재사용한다.
    AssignmentActor staffActor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L));

    AssignmentDetailResponse response =
        assignmentService.getDetail(staffActor, savedAssignment.getId());

    assertThat(response.id()).isEqualTo(savedAssignment.getId());
    assertThat(response.status()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
    assertThat(response.canSubmit()).isTrue();
  }

  @Test
  void hqAdminNeedsActiveBranchMembershipToChangeAssignee() {
    jdbcTemplate.update(
        """
        UPDATE branch_memberships SET status = 'INACTIVE', unassigned_at = NOW()
        WHERE tenant_id = 1 AND branch_id = 101 AND tenant_membership_id = 1
        """);

    assertChangeDenied(hqActor, request(2L, 0L), OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    assertThat(assignmentService.getDetail(hqActor, savedAssignment.getId()).id())
        .isEqualTo(savedAssignment.getId());
  }

  @Test
  void usesTenantMembershipIdAndRejectsInactiveBranchMembership() {
    assertChangeDenied(hqActor, request(6L, 0L), TaskErrorCode.TASK_ACCESS_DENIED);
    var response =
        assignmentService.changeAssignee(hqActor, savedAssignment.getId(), request(60L, 0L));
    assertThat(response.assigneeMembershipId()).isEqualTo(60L);

    jdbcTemplate.update(
        """
        UPDATE branch_memberships SET status = 'INACTIVE', unassigned_at = NOW()
        WHERE tenant_id = 1 AND branch_id = 101 AND tenant_membership_id = 60
        """);
    assertChangeDenied(hqActor, request(60L, response.version()), TaskErrorCode.TASK_ACCESS_DENIED);
  }

  @Test
  void managersAndStaffSeeOnlyAssignmentsAllowedByTheirBranchRoles() {
    jdbcTemplate.update(
        """
        UPDATE branch_memberships SET role = 'MANAGER'
        WHERE tenant_id = 1 AND branch_id = 102 AND tenant_membership_id = 2
        """);
    TaskAssignment managed = createAssignment(102L, 5L);
    savedAssignment.changeAssignee(60L);
    taskAssignmentRepository.saveAndFlush(savedAssignment);

    var principal =
        new AuthenticatedUser(
            2L, "staff@example.com", "직원", UserStatus.ACTIVE, TenantContext.tenant(1L));
    AssignmentActor actor = assignmentActorResolver.resolve(principal, 1L);

    assertThat(assignmentService.getList(actor, null, null, null, 0, 20).items())
        .hasSize(1)
        .allSatisfy(item -> assertThat(item.branchId()).isEqualTo(102L));
    assertThat(assignmentService.getDetail(actor, managed.getId()).id()).isEqualTo(managed.getId());
    assertThatThrownBy(() -> assignmentService.getDetail(actor, savedAssignment.getId()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));
    assertThat(
            assignmentService
                .changeAssignee(actor, managed.getId(), request(2L, managed.getVersion()))
                .assigneeMembershipId())
        .isEqualTo(2L);
  }

  @Test
  void inactiveBranchIsHiddenFromAssignmentListsAndDetails() {
    jdbcTemplate.update("UPDATE branches SET status = 'INACTIVE' WHERE id = 101");

    assertThat(assignmentService.getList(hqActor, null, null, null, 0, 20).items()).isEmpty();
    assertThatThrownBy(() -> assignmentService.getDetail(hqActor, savedAssignment.getId()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));
  }

  private void assertChangeDenied(
      AssignmentActor actor, AssigneeUpdateRequest request, ErrorCode code) {
    assertThatThrownBy(
            () -> assignmentService.changeAssignee(actor, savedAssignment.getId(), request))
        .isInstanceOfSatisfying(
            BusinessException.class, error -> assertThat(error.getErrorCode()).isEqualTo(code));
  }

  private TaskAssignment createAssignment(Long branchId, Long tenantMembershipId) {
    TaskAssignment assignment =
        TaskAssignment.create(
            1L, savedTask.getId(), branchId, tenantMembershipId, 1L, LocalDateTime.now());
    return taskAssignmentRepository.saveAndFlush(assignment);
  }

  private AssigneeUpdateRequest request(Long membershipId, Long version) {
    AssigneeUpdateRequest request = new AssigneeUpdateRequest();
    request.setAssigneeMembershipId(membershipId);
    request.setVersion(version);
    return request;
  }

  private void insertTestData() {
    jdbcTemplate.update(
        """
      INSERT INTO users
        (id, email, display_name, status, email_verified_at, created_at, updated_at)
      VALUES
        (1, 'hq@example.com', '본사 관리자', 'ACTIVE', NOW(), NOW(), NOW()),
        (2, 'staff@example.com', '직원', 'ACTIVE', NOW(), NOW(), NOW()),
        (3, 'inactive@example.com', '비활성 직원', 'ACTIVE', NOW(), NOW(), NOW()),
        (4, 'other@example.com', '다른 테넌트 직원', 'ACTIVE', NOW(), NOW(), NOW()),
        (5, 'other-branch@example.com', '다른 지점 직원', 'ACTIVE', NOW(), NOW(), NOW()),
        (6, 'assignee@example.com', '담당 직원', 'ACTIVE', NOW(), NOW(), NOW())
      """);

    jdbcTemplate.update(
        """
      INSERT INTO tenants (id, name, created_at, updated_at)
      VALUES
        (1, '테스트 테넌트', NOW(), NOW()),
        (2, '다른 테넌트', NOW(), NOW())
      """);

    jdbcTemplate.update(
        """
      INSERT INTO tenant_memberships
        (id, tenant_id, user_id, role, status, joined_at, ended_at, created_at, updated_at)
      VALUES
        (1, 1, 1, 'HQ_ADMIN', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (2, 1, 2, 'MEMBER', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (3, 1, 3, 'MEMBER', 'INACTIVE', DATE_SUB(NOW(), INTERVAL 1 DAY),
         NOW(), NOW(), NOW()),
        (4, 2, 4, 'MEMBER', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (5, 1, 5, 'MEMBER', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (60, 1, 6, 'MEMBER', 'ACTIVE', NOW(), NULL, NOW(), NOW())
      """);

    jdbcTemplate.update(
        """
      INSERT INTO branches
        (id, tenant_id, name, address, status, created_at, updated_at)
      VALUES
        (101, 1, '테스트 지점', '서울시', 'ACTIVE', NOW(), NOW()),
        (102, 1, '다른 지점', '부산시', 'ACTIVE', NOW(), NOW()),
        (201, 2, '다른 테넌트 지점', '대구시', 'ACTIVE', NOW(), NOW())
      """);

    jdbcTemplate.update(
        """
      INSERT INTO branch_memberships
        (tenant_id, branch_id, tenant_membership_id, role, status,
         assigned_at, unassigned_at, created_at, updated_at)
      VALUES
        (1, 101, 1, 'STAFF', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (1, 101, 2, 'STAFF', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (1, 102, 2, 'STAFF', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (1, 101, 3, 'STAFF', 'INACTIVE',
         DATE_SUB(NOW(), INTERVAL 1 DAY), NOW(), NOW(), NOW()),
        (1, 102, 5, 'STAFF', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (1, 101, 60, 'STAFF', 'ACTIVE', NOW(), NULL, NOW(), NOW()),
        (2, 201, 4, 'STAFF', 'ACTIVE', NOW(), NULL, NOW(), NOW())
      """);
  }

  private void deleteTestData() {
    jdbcTemplate.update("DELETE FROM task_assignments");
    jdbcTemplate.update("DELETE FROM tasks");
    jdbcTemplate.update("DELETE FROM branch_memberships");
    jdbcTemplate.update("DELETE FROM branches");
    jdbcTemplate.update("DELETE FROM tenant_memberships");
    jdbcTemplate.update("DELETE FROM tenants");
    jdbcTemplate.update("DELETE FROM users");
  }
}
