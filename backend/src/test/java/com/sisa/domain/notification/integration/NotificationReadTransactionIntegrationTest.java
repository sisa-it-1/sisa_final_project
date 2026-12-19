package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.notification.dto.response.NotificationReadResponse;
import com.sisa.domain.notification.service.NotificationCommandService;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class NotificationReadTransactionIntegrationTest {
  @Autowired private NotificationCommandService commandService;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;
  @Autowired private PlatformTransactionManager transactionManager;
  private static final LocalDateTime BASE_TIME = LocalDateTime.of(2026, 1, 1, 12, 0);
  private Fixture first;
  private Long oldest;
  private Long newest;
  private Long alreadyRead;

  @BeforeEach
  void setUp() {
    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              first = createFixture();
              oldest = insertNotification(first, first.userId(), "CONCURRENT_OLD", BASE_TIME, null);
              newest = insertNotification(first, first.userId(), "CONCURRENT_NEW", BASE_TIME, null);
              alreadyRead =
                  insertNotification(
                      first,
                      first.userId(),
                      "CONCURRENT_READ",
                      BASE_TIME,
                      BASE_TIME.plusMinutes(1));
            });
  }

  @AfterEach
  void cleanUp() {
    if (first == null) return;
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              for (String table :
                  List.of(
                      "notifications",
                      "reports",
                      "task_assignments",
                      "tasks",
                      "branches",
                      "tenant_memberships")) {
                jdbc.update("DELETE FROM " + table + " WHERE tenant_id = ?", first.tenantId());
              }
              jdbc.update("DELETE FROM tenants WHERE id = ?", first.tenantId());
              jdbc.update("DELETE FROM users WHERE id = ?", first.userId());
            });
  }

  private LocalDateTime persistedReadAt(Long id) {
    return jdbc.queryForObject(
        "SELECT read_at FROM notifications WHERE id = ?", LocalDateTime.class, id);
  }

  private NotificationReadResponse markRead(Long id) {
    return commandService.markAsRead(notificationPrincipal(first.tenantId(), first.userId()), id);
  }

  @Test
  @DisplayName("外側のトランザクションのコミットで既読状態を保存する")
  void commitsReadState() {
    var response =
        new TransactionTemplate(transactionManager)
            .execute(
                status -> {
                  var result = markRead(oldest);
                  entityManager.flush();
                  assertThat(persistedReadAt(oldest)).isEqualTo(result.readAt());
                  return result;
                });
    assertThat(response).isNotNull();
    assertThat(response.readAt()).isNotNull();
    assertThat(persistedReadAt(oldest)).isEqualTo(response.readAt());
  }

  @Test
  @DisplayName("外側のロールバックで未読状態に戻る")
  void rollsBackReadState() {
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              var response = markRead(oldest);
              entityManager.flush();
              assertThat(response.readAt()).isNotNull();
              assertThat(persistedReadAt(oldest)).isEqualTo(response.readAt());
              status.setRollbackOnly();
            });
    assertThat(persistedReadAt(oldest)).isNull();
  }

  @Test
  @DisplayName("複数通知の既読処理をまとめてロールバックする")
  void rollsBackMultipleReads() {
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              var one = markRead(oldest);
              var two = markRead(newest);
              entityManager.flush();
              assertThat(persistedReadAt(oldest)).isEqualTo(one.readAt()).isNotNull();
              assertThat(persistedReadAt(newest)).isEqualTo(two.readAt()).isNotNull();
              status.setRollbackOnly();
            });
    assertThat(persistedReadAt(oldest)).isNull();
    assertThat(persistedReadAt(newest)).isNull();
  }

  @Test
  @DisplayName("ロールバック後も既存の既読日時を維持する")
  void preservesCommittedReadState() {
    var committed = markRead(oldest);
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              assertThat(markRead(oldest).readAt()).isEqualTo(committed.readAt());
              assertThat(markRead(alreadyRead).readAt()).isEqualTo(BASE_TIME.plusMinutes(1));
              markRead(newest);
              entityManager.flush();
              assertThat(persistedReadAt(newest)).isNotNull();
              status.setRollbackOnly();
            });
    assertThat(persistedReadAt(oldest)).isEqualTo(committed.readAt()).isNotNull();
    assertThat(persistedReadAt(alreadyRead)).isEqualTo(BASE_TIME.plusMinutes(1));
    assertThat(persistedReadAt(newest)).isNull();
  }

  private Long insertNotification(
      Fixture fixture,
      Long recipientId,
      String eventKey,
      LocalDateTime createdAt,
      LocalDateTime readAt) {
    jdbc.update(
        """
        INSERT INTO notifications
          (tenant_id, recipient_user_id, assignment_id,
           event_type, event_key, message,
           read_at, created_at, updated_at)
        VALUES (?, ?, ?, 'TASK_ASSIGNED', ?, '通知テスト', ?, ?, ?)
        """,
        fixture.tenantId(),
        recipientId,
        fixture.assignmentId(),
        eventKey,
        readAt,
        createdAt,
        createdAt);

    return lastId();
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

  private AuthenticatedUser notificationPrincipal(Long tenantId, Long userId) {
    return new AuthenticatedUser(
        userId,
        "notification@example.com",
        "通知テスト",
        UserStatus.ACTIVE,
        TenantContext.tenant(tenantId));
  }
}
