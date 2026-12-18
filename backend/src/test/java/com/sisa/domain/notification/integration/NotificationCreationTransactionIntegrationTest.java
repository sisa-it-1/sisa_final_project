package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.support.container.TestcontainersConfiguration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 通知生成と業務トランザクションの原子性を検証する。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class NotificationCreationTransactionIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private NotificationCreationService service;
  @Autowired private PlatformTransactionManager transactionManager;

  private Fixture fixture;

  @BeforeEach
  void setUp() {
    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

    fixture = new TransactionTemplate(transactionManager).execute(status -> createFixture());

    assertThat(fixture).isNotNull();
  }

  @AfterEach
  void cleanUp() {
    if (fixture == null) {
      return;
    }

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              Long taskId =
                  jdbc.queryForObject(
                      "SELECT task_id FROM task_assignments WHERE tenant_id = ? AND id = ?",
                      Long.class,
                      fixture.tenantId(),
                      fixture.assignmentId());

              Long branchId =
                  jdbc.queryForObject(
                      "SELECT branch_id FROM task_assignments WHERE tenant_id = ? AND id = ?",
                      Long.class,
                      fixture.tenantId(),
                      fixture.assignmentId());

              jdbc.update("DELETE FROM notifications WHERE tenant_id = ?", fixture.tenantId());

              jdbc.update(
                  "DELETE FROM reports WHERE tenant_id = ? AND assignment_id = ?",
                  fixture.tenantId(),
                  fixture.assignmentId());

              jdbc.update(
                  "DELETE FROM task_assignments WHERE tenant_id = ? AND id = ?",
                  fixture.tenantId(),
                  fixture.assignmentId());

              jdbc.update(
                  "DELETE FROM tasks WHERE tenant_id = ? AND id = ?", fixture.tenantId(), taskId);

              jdbc.update(
                  "DELETE FROM branches WHERE tenant_id = ? AND id = ?",
                  fixture.tenantId(),
                  branchId);

              jdbc.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", fixture.tenantId());

              jdbc.update("DELETE FROM tenants WHERE id = ?", fixture.tenantId());

              jdbc.update("DELETE FROM users WHERE id = ?", fixture.userId());
            });
  }

  @Test
  @DisplayName("外側のトランザクションが成功すると通知もコミットされる")
  void commitsNotificationWithOuterTransaction() {
    transaction()
        .executeWithoutResult(
            status -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();

              assign(1L);

              assertThat(count()).isEqualTo(1L);
            });

    assertThat(count()).isEqualTo(1L);
    assertThat(eventKeys()).containsExactly(assignmentKey(1L));
  }

  @Test
  @DisplayName("業務割当通知は外側のトランザクションと共にロールバックされる")
  void rollsBackAssignmentNotification() {
    assertThatThrownBy(
            () ->
                transaction()
                    .executeWithoutResult(
                        status -> {
                          assign(1L);

                          assertThat(count()).isEqualTo(1L);

                          throw new ForcedRollbackException();
                        }))
        .isInstanceOf(ForcedRollbackException.class);

    assertThat(count()).isZero();
  }

  @Test
  @DisplayName("報告承認通知は外側のトランザクションと共にロールバックされる")
  void rollsBackApprovalNotification() {
    assertThatThrownBy(
            () ->
                transaction()
                    .executeWithoutResult(
                        status -> {
                          review(NotificationEventType.REPORT_APPROVED);

                          assertThat(count()).isEqualTo(1L);

                          throw new ForcedRollbackException();
                        }))
        .isInstanceOf(ForcedRollbackException.class);

    assertThat(count()).isZero();
  }

  @Test
  @DisplayName("報告差戻し通知は外側のトランザクションと共にロールバックされる")
  void rollsBackRejectionNotification() {
    assertThatThrownBy(
            () ->
                transaction()
                    .executeWithoutResult(
                        status -> {
                          review(NotificationEventType.REPORT_REJECTED);

                          assertThat(count()).isEqualTo(1L);

                          throw new ForcedRollbackException();
                        }))
        .isInstanceOf(ForcedRollbackException.class);

    assertThat(count()).isZero();
  }

  @Test
  @DisplayName("ロールバック時に既存通知を保持し新規通知だけを取り消す")
  void preservesCommittedNotificationOnRollback() {
    assign(1L);

    assertThat(count()).isEqualTo(1L);

    Long originalId =
        jdbc.queryForObject(
            """
        SELECT id FROM notifications
        WHERE tenant_id = ? AND event_key = ?
        """,
            Long.class,
            fixture.tenantId(),
            assignmentKey(1L));

    assertThatThrownBy(
            () ->
                transaction()
                    .executeWithoutResult(
                        status -> {
                          assign(1L);
                          assign(2L);

                          assertThat(count()).isEqualTo(2L);

                          throw new ForcedRollbackException();
                        }))
        .isInstanceOf(ForcedRollbackException.class);

    assertThat(count()).isEqualTo(1L);
    assertThat(eventKeys()).containsExactly(assignmentKey(1L));

    assertThat(
            jdbc.queryForObject(
                """
        SELECT id FROM notifications
        WHERE tenant_id = ? AND event_key = ?
        """,
                Long.class,
                fixture.tenantId(),
                assignmentKey(1L)))
        .isEqualTo(originalId);
  }

  @Test
  @DisplayName("外部キー違反時に同一トランザクションの先行通知も取り消す")
  void rollsBackEarlierNotificationOnForeignKeyFailure() {
    assertThatThrownBy(
            () ->
                transaction()
                    .executeWithoutResult(
                        status -> {
                          assign(1L);

                          assertThat(count()).isEqualTo(1L);

                          service.notifyTaskAssigned(
                              fixture.tenantId(), fixture.userId(), Long.MAX_VALUE, 1L);
                        }))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(count()).isZero();
  }

  @Test
  @DisplayName("業務データの変更と通知生成を同時にロールバックする")
  void rollsBackBusinessDataAndNotificationTogether() {
    String originalTitle = taskTitle();

    assertThatThrownBy(
            () ->
                transaction()
                    .executeWithoutResult(
                        status -> {
                          int updated =
                              jdbc.update(
                                  """
              UPDATE tasks
              SET title = 'ROLLBACK_TEST'
              WHERE tenant_id = ?
                AND id = (
                  SELECT task_id FROM task_assignments
                  WHERE tenant_id = ? AND id = ?
                )
              """,
                                  fixture.tenantId(),
                                  fixture.tenantId(),
                                  fixture.assignmentId());

                          assertThat(updated).isEqualTo(1);
                          assertThat(taskTitle()).isEqualTo("ROLLBACK_TEST");

                          assign(1L);

                          assertThat(count()).isEqualTo(1L);

                          throw new ForcedRollbackException();
                        }))
        .isInstanceOf(ForcedRollbackException.class);

    assertThat(taskTitle()).isEqualTo(originalTitle);
    assertThat(count()).isZero();
  }

  private TransactionTemplate transaction() {
    return new TransactionTemplate(transactionManager);
  }

  private void assign(Long version) {
    service.notifyTaskAssigned(
        fixture.tenantId(), fixture.userId(), fixture.assignmentId(), version);
  }

  private void review(NotificationEventType eventType) {
    service.notifyReportReviewed(
        fixture.tenantId(),
        fixture.userId(),
        fixture.assignmentId(),
        fixture.reportId(),
        eventType);
  }

  private String assignmentKey(Long version) {
    return "TASK_ASSIGNED:" + fixture.assignmentId() + ":" + version;
  }

  private Long count() {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM notifications WHERE tenant_id = ?", Long.class, fixture.tenantId());
  }

  private List<String> eventKeys() {
    return jdbc.queryForList(
        """
        SELECT event_key FROM notifications
        WHERE tenant_id = ? AND recipient_user_id = ?
        """,
        String.class,
        fixture.tenantId(),
        fixture.userId());
  }

  private String taskTitle() {
    return jdbc.queryForObject(
        """
        SELECT t.title
        FROM tasks t
        JOIN task_assignments a
          ON a.tenant_id = t.tenant_id AND a.task_id = t.id
        WHERE a.tenant_id = ? AND a.id = ?
        """,
        String.class,
        fixture.tenantId(),
        fixture.assignmentId());
  }

  private static final class ForcedRollbackException extends RuntimeException {}

  private Fixture createFixture() {
    Long userId = createUser();

    jdbc.update(
        """
        INSERT INTO tenants (name, created_at, updated_at)
        VALUES (?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        "notification-" + UUID.randomUUID());

    Long tenantId = lastId();

    addMembership(tenantId, userId);

    Long assignmentId = createAssignment(tenantId, userId);
    Long reportId = createReport(tenantId, assignmentId, userId);

    return new Fixture(tenantId, userId, assignmentId, reportId);
  }

  private Long createUser() {
    jdbc.update(
        """
        INSERT INTO users
          (email, display_name, status, email_verified_at, created_at, updated_at)
        VALUES (?, '通知テスト', 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        UUID.randomUUID() + "@example.com");

    return lastId();
  }

  private void addMembership(Long tenantId, Long userId) {
    jdbc.update(
        """
        INSERT INTO tenant_memberships
          (tenant_id, user_id, role, joined_at, created_at, updated_at)
        VALUES (?, ?, 'HQ_ADMIN',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId);
  }

  private Long createAssignment(Long tenantId, Long userId) {
    jdbc.update(
        """
        INSERT INTO branches (tenant_id, name, created_at, updated_at)
        VALUES (?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        "branch-" + UUID.randomUUID());

    Long branchId = lastId();

    jdbc.update(
        """
        INSERT INTO tasks
          (tenant_id, created_by, title, created_at, updated_at)
        VALUES (?, ?, '通知テスト', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId);

    Long taskId = lastId();

    jdbc.update(
        """
        INSERT INTO task_assignments
          (tenant_id, task_id, branch_id, assigned_by,
           assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        taskId,
        branchId,
        userId);

    return lastId();
  }

  private Long createReport(Long tenantId, Long assignmentId, Long userId) {
    jdbc.update(
        """
        INSERT INTO reports
          (tenant_id, assignment_id, revision_no, submitted_by, memo,
           submitted_at, created_at, updated_at)
        VALUES (?, ?, 1, ?, '報告テスト',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        assignmentId,
        userId);

    return lastId();
  }

  private Long lastId() {
    return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
  }

  private record Fixture(Long tenantId, Long userId, Long assignmentId, Long reportId) {}
}
