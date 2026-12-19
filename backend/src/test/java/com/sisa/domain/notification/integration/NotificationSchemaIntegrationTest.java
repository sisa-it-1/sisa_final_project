package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.support.container.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 通知テーブルのマイグレーションとDB制約を検証する。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class NotificationSchemaIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  private Fixture first;
  private Fixture second;
  private Long anotherRecipient;
  private Long anotherReport;

  @BeforeEach
  void setUp() {
    first = createFixture();
    second = createFixture();

    anotherRecipient = createUser();
    addMembership(first.tenantId(), anotherRecipient);

    Long anotherAssignment = createAssignment(first.tenantId(), first.userId());
    anotherReport = createReport(first.tenantId(), anotherAssignment, first.userId());
  }

  @Test
  @DisplayName("Flyway V5が正常に適用されている")
  void appliesNotificationMigration() {
    assertThat(
            jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM flyway_schema_history
                WHERE version = '5' AND success = 1
                """,
                Long.class))
        .isEqualTo(1L);
  }

  @Test
  @DisplayName("業務割当通知を未読状態で保存できる")
  void storesAssignmentNotification() {
    insert(
        first.tenantId(),
        first.userId(),
        first.assignmentId(),
        null,
        "TASK_ASSIGNED",
        "ASSIGNMENT:1:ASSIGNED");

    assertThat(
            jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM notifications
                WHERE tenant_id = ?
                  AND recipient_user_id = ?
                  AND assignment_id = ?
                  AND report_id IS NULL
                  AND read_at IS NULL
                """,
                Long.class,
                first.tenantId(),
                first.userId(),
                first.assignmentId()))
        .isEqualTo(1L);
  }

  @Test
  @DisplayName("報告通知を保存できる")
  void storesReportNotification() {
    insert(
        first.tenantId(),
        first.userId(),
        first.assignmentId(),
        first.reportId(),
        "REPORT_SUBMITTED",
        "REPORT:1:SUBMITTED");

    assertThat(
            jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM notifications
                WHERE tenant_id = ?
                  AND report_id = ?
                  AND event_type = 'REPORT_SUBMITTED'
                """,
                Long.class,
                first.tenantId(),
                first.reportId()))
        .isEqualTo(1L);
  }

  @Test
  @DisplayName("同一受信者への同一イベントの重複を拒否する")
  void rejectsDuplicateEvent() {
    insert(
        first.tenantId(), first.userId(), first.assignmentId(), null, "TASK_ASSIGNED", "DUPLICATE");

    assertThatThrownBy(
            () ->
                insert(
                    first.tenantId(),
                    first.userId(),
                    first.assignmentId(),
                    null,
                    "TASK_ASSIGNED",
                    "DUPLICATE"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("uq_notifications_recipient_event");
  }

  @Test
  @DisplayName("異なる受信者への同一イベントを許可する")
  void allowsSameEventForDifferentRecipients() {
    insert(first.tenantId(), first.userId(), first.assignmentId(), null, "TASK_ASSIGNED", "SHARED");

    insert(
        first.tenantId(), anotherRecipient, first.assignmentId(), null, "TASK_ASSIGNED", "SHARED");

    assertThat(
            jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM notifications
                WHERE tenant_id = ? AND event_key = 'SHARED'
                """,
                Long.class,
                first.tenantId()))
        .isEqualTo(2L);
  }

  @Test
  @DisplayName("他社の受信者を参照できない")
  void rejectsCrossTenantRecipient() {
    assertThatThrownBy(
            () ->
                insert(
                    first.tenantId(),
                    second.userId(),
                    first.assignmentId(),
                    null,
                    "TASK_ASSIGNED",
                    "INVALID"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("fk_notifications_recipient");
  }

  @Test
  @DisplayName("他社の業務割当を参照できない")
  void rejectsCrossTenantAssignment() {
    assertThatThrownBy(
            () ->
                insert(
                    first.tenantId(),
                    first.userId(),
                    second.assignmentId(),
                    null,
                    "TASK_ASSIGNED",
                    "INVALID"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("fk_notifications_assignment");
  }

  @Test
  @DisplayName("他社の報告を参照できない")
  void rejectsCrossTenantReport() {
    assertThatThrownBy(
            () ->
                insert(
                    first.tenantId(),
                    first.userId(),
                    first.assignmentId(),
                    second.reportId(),
                    "REPORT_SUBMITTED",
                    "INVALID"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("fk_notifications_report");
  }

  @Test
  @DisplayName("同じ会社でも別の業務割当の報告を参照できない")
  void rejectsReportFromDifferentAssignment() {
    assertThatThrownBy(
            () ->
                insert(
                    first.tenantId(),
                    first.userId(),
                    first.assignmentId(),
                    anotherReport,
                    "REPORT_SUBMITTED",
                    "INVALID"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasStackTraceContaining("fk_notifications_report");
  }

  @Test
  @DisplayName("未定義のイベント種別を拒否する")
  void rejectsUnknownEventType() {
    assertThatThrownBy(
            () ->
                insert(
                    first.tenantId(),
                    first.userId(),
                    first.assignmentId(),
                    first.reportId(),
                    "UNKNOWN",
                    "INVALID"))
        .isInstanceOfSatisfying(
            UncategorizedSQLException.class,
            exception -> {
              assertThat(exception.getSQLException().getErrorCode()).isEqualTo(3819);
              assertThat(exception.getSQLException().getSQLState()).isEqualTo("HY000");
              assertThat(exception.getSQLException().getMessage())
                  .contains("chk_notifications_event_type");
            });
  }

  @Test
  @DisplayName("業務割当通知に報告IDを指定できない")
  void rejectsReportIdForAssignmentEvent() {
    assertThatThrownBy(
            () ->
                insert(
                    first.tenantId(),
                    first.userId(),
                    first.assignmentId(),
                    first.reportId(),
                    "TASK_ASSIGNED",
                    "INVALID"))
        .isInstanceOfSatisfying(
            UncategorizedSQLException.class,
            exception -> {
              assertThat(exception.getSQLException().getErrorCode()).isEqualTo(3819);
              assertThat(exception.getSQLException().getSQLState()).isEqualTo("HY000");
              assertThat(exception.getSQLException().getMessage())
                  .contains("chk_notifications_report_required");
            });
  }

  @Test
  @DisplayName("報告通知には報告IDが必要である")
  void rejectsMissingReportId() {
    assertThatThrownBy(
            () ->
                insert(
                    first.tenantId(),
                    first.userId(),
                    first.assignmentId(),
                    null,
                    "REPORT_SUBMITTED",
                    "INVALID"))
        .isInstanceOfSatisfying(
            UncategorizedSQLException.class,
            exception -> {
              assertThat(exception.getSQLException().getErrorCode()).isEqualTo(3819);
              assertThat(exception.getSQLException().getSQLState()).isEqualTo("HY000");
              assertThat(exception.getSQLException().getMessage())
                  .contains("chk_notifications_report_required");
            });
  }

  private void insert(
      Long tenantId,
      Long recipientId,
      Long assignmentId,
      Long reportId,
      String eventType,
      String eventKey) {
    jdbc.update(
        """
        INSERT INTO notifications
          (tenant_id, recipient_user_id, assignment_id, report_id,
           event_type, event_key, message, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, '通知テスト', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        recipientId,
        assignmentId,
        reportId,
        eventType,
        eventKey);
  }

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
