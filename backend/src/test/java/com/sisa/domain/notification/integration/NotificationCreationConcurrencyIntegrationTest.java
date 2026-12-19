package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.support.container.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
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

/** 独立したトランザクション間で通知の重複防止を検証する。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class NotificationCreationConcurrencyIntegrationTest {

  private static final int WORKERS = 8;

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
  @DisplayName("同一割当イベントの同時登録でも通知は1件だけ保存される")
  void deduplicatesConcurrentAssignmentEvents() throws Exception {
    runConcurrently(index -> assign(1L));

    assertThat(count()).isEqualTo(1L);

    assertThat(eventKeys()).containsExactly("TASK_ASSIGNED:" + fixture.assignmentId() + ":1");
  }

  @Test
  @DisplayName("異なる割当バージョンの同時登録を失わない")
  void preservesConcurrentDistinctAssignmentEvents() throws Exception {
    runConcurrently(index -> assign((long) index));

    assertThat(count()).isEqualTo((long) WORKERS);

    List<String> expected = new ArrayList<>();

    for (int index = 0; index < WORKERS; index++) {
      expected.add("TASK_ASSIGNED:" + fixture.assignmentId() + ":" + index);
    }

    assertThat(eventKeys()).containsExactlyInAnyOrderElementsOf(expected);
  }

  @Test
  @DisplayName("同一報告承認イベントの同時登録で重複しない")
  void deduplicatesConcurrentApprovalEvents() throws Exception {
    runConcurrently(index -> review(NotificationEventType.REPORT_APPROVED));

    assertThat(count()).isEqualTo(1L);

    assertThat(eventKeys()).containsExactly("REPORT_APPROVED:" + fixture.reportId());
  }

  @Test
  @DisplayName("同一報告差戻しイベントの同時登録で重複しない")
  void deduplicatesConcurrentRejectionEvents() throws Exception {
    runConcurrently(index -> review(NotificationEventType.REPORT_REJECTED));

    assertThat(count()).isEqualTo(1L);

    assertThat(eventKeys()).containsExactly("REPORT_REJECTED:" + fixture.reportId());
  }

  private void runConcurrently(IntConsumer action) throws Exception {
    ExecutorService executor = Executors.newFixedThreadPool(WORKERS);

    CountDownLatch ready = new CountDownLatch(WORKERS);
    CountDownLatch start = new CountDownLatch(1);

    List<Future<?>> futures = new ArrayList<>();

    try {
      for (int index = 0; index < WORKERS; index++) {
        final int workerIndex = index;

        futures.add(
            executor.submit(
                () -> {
                  ready.countDown();

                  if (!start.await(20, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Start barrier timed out.");
                  }

                  assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                      .isFalse();

                  action.accept(workerIndex);

                  assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                      .isFalse();

                  return null;
                }));
      }

      assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();

      start.countDown();

      for (Future<?> future : futures) {
        future.get(60, TimeUnit.SECONDS);
      }
    } finally {
      start.countDown();
      executor.shutdownNow();

      assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
    }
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
