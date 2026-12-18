package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.organization.service.MembershipAccessService;
import com.sisa.domain.task.dto.AssigneeUpdateRequest;
import com.sisa.domain.task.dto.AssigneeUpdateResponse;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.config.JpaAuditingConfig;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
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
  AssignmentService.class,
  NotificationCreationService.class
})
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class NotificationAssignmentIntegrationTest {

  @Container
  static final MySQLContainer mysql =
      new MySQLContainer(DockerImageName.parse("mysql:8.4"))
          .withCommand("--skip-log-bin")
          .withDatabaseName("sisa_notification_assignment_test")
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

  @Autowired private AssignmentActorResolver assignmentActorResolver;

  @Autowired private TaskRepository taskRepository;

  @Autowired private TaskAssignmentRepository taskAssignmentRepository;

  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private NotificationCreationService notificationCreationService;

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

  private AssigneeUpdateResponse assign(Long membershipId, Long version) {
    return assignmentService.changeAssignee(
        hqActor, savedAssignment.getId(), request(membershipId, version));
  }

  private long notificationCount() {
    return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications", Long.class);
  }

  private void assertNotification(long userId, Long version) {
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE tenant_id = 1 AND assignment_id = ? AND recipient_user_id = ? AND event_type = 'TASK_ASSIGNED' AND event_key = ? AND report_id IS NULL AND read_at IS NULL",
                Long.class,
                savedAssignment.getId(),
                userId,
                "TASK_ASSIGNED:" + savedAssignment.getId() + ":" + version))
        .isEqualTo(1L);
  }

  @Test
  void firstAssignmentUsesUserIdAndPersistedVersion() {
    var response = assign(60L, 0L);
    assertThat(response.assigneeMembershipId()).isEqualTo(60L);
    assertThat(response.version()).isEqualTo(1L);
    assertNotification(6L, response.version());
    assertThat(notificationCount()).isEqualTo(1L);
  }

  @Test
  void reassignmentNotifiesNewRecipient() {
    var first = assign(2L, 0L);
    var second = assign(60L, first.version());
    assertNotification(2L, first.version());
    assertNotification(6L, second.version());
    assertThat(notificationCount()).isEqualTo(2L);
  }

  @Test
  void sameAssigneeDoesNotCreateAnotherNotification() {
    var first = assign(60L, 0L);
    assign(60L, first.version());
    assertNotification(6L, first.version());
    assertThat(notificationCount()).isEqualTo(1L);
  }

  @Test
  void unassignmentDoesNotNotify() {
    var first = assign(60L, 0L);
    var removed = assign(null, first.version());
    assertThat(removed.assigneeMembershipId()).isNull();
    assertThat(notificationCount()).isEqualTo(1L);
  }

  @Test
  void reassignmentAfterRemovalCreatesNewEvent() {
    var first = assign(60L, 0L);
    var removed = assign(null, first.version());
    var second = assign(60L, removed.version());
    assertNotification(6L, first.version());
    assertNotification(6L, second.version());
    assertThat(notificationCount()).isEqualTo(2L);
  }

  @Test
  void crossTenantAssigneeDoesNotNotify() {
    assertChangeDenied(hqActor, request(4L, 0L), TaskErrorCode.TASK_ACCESS_DENIED);
    assertThat(notificationCount()).isZero();
  }

  @Test
  void crossBranchAssigneeDoesNotNotify() {
    assertChangeDenied(hqActor, request(5L, 0L), TaskErrorCode.TASK_ACCESS_DENIED);
    assertThat(notificationCount()).isZero();
  }

  @Test
  void inactiveMembershipDoesNotNotify() {
    assertChangeDenied(hqActor, request(3L, 0L), TaskErrorCode.TASK_ACCESS_DENIED);
    assertThat(notificationCount()).isZero();
  }

  @Test
  void unauthorizedStaffDoesNotNotify() {
    var staff = new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of());
    assertThatThrownBy(
            () ->
                assignmentService.changeAssignee(staff, savedAssignment.getId(), request(60L, 0L)))
        .isInstanceOf(BusinessException.class);
    assertThat(notificationCount()).isZero();
  }

  @Test
  void staleVersionDoesNotNotify() {
    assertChangeDenied(hqActor, request(60L, 99L), TaskErrorCode.TASK_VERSION_CONFLICT);
    assertThat(notificationCount()).isZero();
  }

  @Test
  void invalidAssignmentStatusDoesNotNotify() {
    savedAssignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);
    var updated = taskAssignmentRepository.saveAndFlush(savedAssignment);
    assertChangeDenied(
        hqActor, request(60L, updated.getVersion()), TaskErrorCode.TASK_INVALID_STATUS);
    assertThat(notificationCount()).isZero();
  }

  @Test
  void branchWideAssignmentHasNoPersonalNotification() {
    assertThat(savedAssignment.getTenantMembershipId()).isNull();
    assertThat(notificationCount()).isZero();
  }

  @Test
  void commitsAssignmentAndNotificationTogether() {
    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assign(60L, 0L);
              assertPersistedAssignment(60L, 1L);
              assertNotification(6L, 1L);
            });
    assertPersistedAssignment(60L, 1L);
    assertNotification(6L, 1L);
    assertThat(notificationCount()).isEqualTo(1L);
  }

  @Test
  void outerRollbackRestoresAssignmentAndPreservesPreviousNotification() {
    assign(2L, 0L);
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assign(60L, 1L);
              assertPersistedAssignment(60L, 2L);
              assertNotification(6L, 2L);
              assertThat(notificationCount()).isEqualTo(2L);
              status.setRollbackOnly();
            });
    assertPersistedAssignment(2L, 1L);
    assertNotification(2L, 1L);
    assertThat(notificationCount()).isEqualTo(1L);
  }

  @Test
  void notificationInsertFailureRollsBackAssignment() {
    // DDL is executed outside the business transaction, in this dedicated test database.
    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    jdbcTemplate.execute(
        "CREATE TRIGGER test_notification_insert_failure BEFORE INSERT ON notifications FOR EACH ROW SIGNAL SQLSTATE '23000' SET MESSAGE_TEXT = 'forced notification failure'");
    try {
      assertThatThrownBy(() -> assign(60L, 0L))
          .isInstanceOf(DataIntegrityViolationException.class)
          .hasStackTraceContaining("forced notification failure");
      assertPersistedAssignment(null, 0L);
      assertThat(notificationCount()).isZero();
    } finally {
      jdbcTemplate.execute("DROP TRIGGER IF EXISTS test_notification_insert_failure");
    }
  }

  @Test
  void concurrentChangesWithSameVersionProduceOneNotification() throws Exception {
    var executor = Executors.newFixedThreadPool(2);
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try {
      var first = executor.submit(() -> concurrentAssign(2L, ready, start));
      var second = executor.submit(() -> concurrentAssign(60L, ready, start));
      assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      Long a = first.get(60, TimeUnit.SECONDS);
      Long b = second.get(60, TimeUnit.SECONDS);
      assertThat((a == null) != (b == null)).isTrue();
      Long winner = a != null ? a : b;
      assertPersistedAssignment(winner, 1L);
      assertNotification(winner.equals(60L) ? 6L : 2L, 1L);
      assertThat(notificationCount()).isEqualTo(1L);
    } finally {
      start.countDown();
      executor.shutdownNow();
      assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  void replayOfCommittedAssignmentEventDoesNotDuplicateNotification() {
    assign(60L, 0L);
    notificationCreationService.notifyTaskAssigned(1L, 6L, savedAssignment.getId(), 1L);
    assertPersistedAssignment(60L, 1L);
    assertNotification(6L, 1L);
    assertThat(notificationCount()).isEqualTo(1L);
  }

  @Test
  void suspendedRecipientDoesNotReceiveNotification() {
    jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = 6");
    assign(60L, 0L);
    assertPersistedAssignment(60L, 1L);
    assertThat(notificationCount()).isZero();
  }

  private Long concurrentAssign(Long membershipId, CountDownLatch ready, CountDownLatch start)
      throws InterruptedException {
    ready.countDown();
    assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
    try {
      assign(membershipId, 0L);
      return membershipId;
    } catch (BusinessException error) {
      assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_VERSION_CONFLICT);
      return null;
    }
  }

  private void assertPersistedAssignment(Long membershipId, Long version) {
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT tenant_membership_id FROM task_assignments WHERE tenant_id = 1 AND id = ?",
                Long.class,
                savedAssignment.getId()))
        .isEqualTo(membershipId);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT version FROM task_assignments WHERE tenant_id = 1 AND id = ?",
                Long.class,
                savedAssignment.getId()))
        .isEqualTo(version);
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
    jdbcTemplate.update("DELETE FROM notifications");
    jdbcTemplate.update("DELETE FROM task_assignments");
    jdbcTemplate.update("DELETE FROM tasks");
    jdbcTemplate.update("DELETE FROM branch_memberships");
    jdbcTemplate.update("DELETE FROM branches");
    jdbcTemplate.update("DELETE FROM tenant_memberships");
    jdbcTemplate.update("DELETE FROM tenants");
    jdbcTemplate.update("DELETE FROM users");
  }
}
