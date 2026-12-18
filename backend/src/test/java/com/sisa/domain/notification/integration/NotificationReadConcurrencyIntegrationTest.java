package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.notification.dto.response.NotificationReadResponse;
import com.sisa.domain.notification.service.NotificationCommandService;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
class NotificationReadConcurrencyIntegrationTest {
  @Autowired private NotificationCommandService commandService;
  @Autowired private JdbcTemplate jdbc;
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

  private List<NotificationReadResponse> concurrentReads(List<Long> ids) throws Exception {
    var executor = Executors.newFixedThreadPool(ids.size());
    var ready = new CountDownLatch(ids.size());
    var start = new CountDownLatch(1);
    List<Future<NotificationReadResponse>> futures = new ArrayList<>();
    try {
      for (Long id : ids) {
        futures.add(
            executor.submit(
                () -> {
                  assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                      .isFalse();
                  ready.countDown();
                  assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
                  return commandService.markAsRead(
                      notificationPrincipal(first.tenantId(), first.userId()), id);
                }));
      }
      assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      List<NotificationReadResponse> results = new ArrayList<>();
      for (var future : futures) results.add(future.get(60, TimeUnit.SECONDS));
      return results;
    } finally {
      start.countDown();
      executor.shutdownNow();
      assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  @DisplayName("同一通知の同時既読処理で最初の日時を保持する")
  void concurrentReadsPreserveFirstTimestamp() throws Exception {
    var results = concurrentReads(java.util.Collections.nCopies(8, oldest));
    LocalDateTime persisted = persistedReadAt(oldest);
    assertThat(persisted).isNotNull();
    assertThat(results)
        .hasSize(8)
        .allSatisfy(
            response -> {
              assertThat(response.id()).isEqualTo(oldest);
              assertThat(response.readAt()).isEqualTo(persisted);
            });
    assertThat(persistedReadAt(newest)).isNull();
  }

  @Test
  @DisplayName("異なる通知の同時既読処理を独立して保存する")
  void concurrentReadsOfDifferentNotifications() throws Exception {
    var results =
        concurrentReads(List.of(oldest, newest, oldest, newest, oldest, newest, oldest, newest));
    assertThat(persistedReadAt(oldest)).isNotNull();
    assertThat(persistedReadAt(newest)).isNotNull();
    assertThat(results)
        .hasSize(8)
        .allSatisfy(
            response -> {
              assertThat(response.id()).isIn(oldest, newest);
              assertThat(response.readAt()).isEqualTo(persistedReadAt(response.id()));
            });
  }

  @Test
  @DisplayName("既読済み通知への同時要求で保存済み日時を維持する")
  void concurrentReadsPreserveExistingTimestamp() throws Exception {
    var results = concurrentReads(java.util.Collections.nCopies(8, alreadyRead));
    assertThat(results)
        .hasSize(8)
        .allSatisfy(
            response -> {
              assertThat(response.id()).isEqualTo(alreadyRead);
              assertThat(response.readAt()).isEqualTo(BASE_TIME.plusMinutes(1));
            });
    assertThat(persistedReadAt(alreadyRead)).isEqualTo(BASE_TIME.plusMinutes(1));
    assertThat(persistedReadAt(oldest)).isNull();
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
