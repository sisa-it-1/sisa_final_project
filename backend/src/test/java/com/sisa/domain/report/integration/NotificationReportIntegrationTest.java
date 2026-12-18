package com.sisa.domain.report.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.organization.service.MembershipAccessService;
import com.sisa.domain.report.config.ReportServiceConfiguration;
import com.sisa.domain.report.dto.request.ReportApproveRequest;
import com.sisa.domain.report.dto.request.ReportRejectRequest;
import com.sisa.domain.report.dto.request.ReportSubmitRequest;
import com.sisa.domain.report.dto.response.ReportSubmitResponse;
import com.sisa.domain.report.dto.response.ReviewResponse;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.service.ReportReviewService;
import com.sisa.domain.report.service.ReportService;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.domain.task.service.AssignmentTransitionService;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.config.JpaAuditingConfig;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 報告の提出、承認、差戻しと通知の実トランザクション連携を検証する。 */
@Testcontainers
@Execution(ExecutionMode.SAME_THREAD)
@DataJpaTest
@Import({
  JpaAuditingConfig.class,
  MembershipAccessService.class,
  AssignmentActorResolver.class,
  AssignmentTransitionService.class,
  ReportActorResolver.class,
  ReportAssignmentAuthorization.class,
  ReportSubmissionAccessAdapter.class,
  ReportReviewAccessAdapter.class,
  ReportServiceConfiguration.class,
  NotificationCreationService.class
})
@TestPropertySource(
    properties = {
      "app.report.submit.enabled=true",
      "app.report.review.enabled=true",
      "app.report.attachment.enabled=false",
      "app.report.cleanup.enabled=false"
    })
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class NotificationReportIntegrationTest {

  private static final Long TENANT = 1L;
  private static final Long HQ = 1L;
  private static final Long SUBMITTER = 2L;
  private static final Long MANAGER = 3L;
  private static final Long OTHER_TENANT_HQ = 4L;
  private static final Long OTHER_BRANCH_MANAGER = 5L;
  private static final Long OVERLAPPING_ADMIN = 6L;
  private static final Long OTHER_STAFF = 9L;
  private static final Long BRANCH = 101L;
  private static final Long SUBMITTER_MEMBERSHIP = 20L;
  private static final String FAILURE_MESSAGE = "forced report notification failure";

  @Container
  static final MySQLContainer mysql =
      new MySQLContainer(DockerImageName.parse("mysql:8.4"))
          .withCommand("--skip-log-bin")
          .withDatabaseName("sisa_notification_report_test")
          .withUsername("test")
          .withPassword("test");

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", mysql::getJdbcUrl);
    registry.add("spring.datasource.username", mysql::getUsername);
    registry.add("spring.datasource.password", mysql::getPassword);
    registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
  }

  @Autowired private ReportService reportService;
  @Autowired private ReportReviewService reviewService;
  @Autowired private ReportAttachmentRepository attachmentRepository;
  @Autowired private TaskRepository taskRepository;
  @Autowired private TaskAssignmentRepository assignmentRepository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;

  private Long assignmentId;
  private Long attachmentId;

  @BeforeEach
  void setUp() {
    SecurityContextHolder.clearContext();
    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    deleteTestData();
    insertTestData();

    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    Task task = Task.create(TENANT, HQ, "Report notification", "Integration test", now.plusDays(7));
    task.publish(now);
    task = taskRepository.saveAndFlush(task);
    TaskAssignment assignment =
        assignmentRepository.saveAndFlush(
            TaskAssignment.create(TENANT, task.getId(), BRANCH, SUBMITTER_MEMBERSHIP, HQ, now));
    assignmentId = assignment.getId();
    attachmentId = createAttachment(SUBMITTER);
    assertAssignment("ASSIGNED", 0L);
  }

  @AfterEach
  void clearAuthentication() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void submissionNotifiesOnlyEligibleHqAndTargetBranchManagers() {
    ReportSubmitResponse result = submit();
    Long reportId = Long.valueOf(result.id());

    assertThat(result.assignmentStatus()).isEqualTo("IN_REVIEW");
    assertThat(result.revisionNo()).isEqualTo(1);
    assertReport(reportId, "SUBMITTED", 1, 0L);
    assertAssignment("IN_REVIEW", 1L);
    assertAttachment(attachmentId, "ATTACHED", reportId);
    assertSubmissionNotifications(reportId);
    assertThat(notificationCount()).isEqualTo(3L);
  }

  @Test
  void approvalNotifiesOriginalSubmitterNotReviewer() {
    ReportSubmitResponse submitted = submit();
    Long reportId = Long.valueOf(submitted.id());
    ReviewResponse result = approve(MANAGER, TENANT, reportId, submitted.version());

    assertThat(result.assignmentStatus()).isEqualTo("APPROVED");
    assertThat(result.reviewedBy()).isEqualTo(MANAGER.toString());
    assertReport(reportId, "APPROVED", 1, 1L);
    assertAssignment("APPROVED", 2L);
    assertSubmissionNotifications(reportId);
    assertRecipients(reportId, "REPORT_APPROVED", SUBMITTER);
    assertThat(notificationCount()).isEqualTo(4L);
  }

  @Test
  void rejectionNotifiesOriginalSubmitterAndPreservesReason() {
    ReportSubmitResponse submitted = submit();
    Long reportId = Long.valueOf(submitted.id());
    ReviewResponse result = reject(HQ, TENANT, reportId, submitted.version());

    assertThat(result.assignmentStatus()).isEqualTo("REJECTED");
    assertThat(result.rejectionReason()).isEqualTo("Please revise");
    assertThat(
            jdbc.queryForObject(
                "SELECT rejection_reason FROM reports WHERE id = ?", String.class, reportId))
        .isEqualTo("Please revise");
    assertReport(reportId, "REJECTED", 1, 1L);
    assertAssignment("REJECTED", 2L);
    assertSubmissionNotifications(reportId);
    assertRecipients(reportId, "REPORT_REJECTED", SUBMITTER);
    assertThat(notificationCount()).isEqualTo(4L);
  }

  @Test
  void resubmissionUsesNewReportIdAndPreservesPreviousNotifications() {
    ReportSubmitResponse first = submit();
    Long firstId = Long.valueOf(first.id());
    reject(HQ, TENANT, firstId, first.version());
    Long newAttachmentId = createAttachment(SUBMITTER);
    ReportSubmitResponse next = submitAs(SUBMITTER, TENANT, newAttachmentId, 2L);
    Long nextId = Long.valueOf(next.id());

    assertThat(nextId).isNotEqualTo(firstId);
    assertThat(next.revisionNo()).isEqualTo(2);
    assertReport(firstId, "REJECTED", 1, 1L);
    assertReport(nextId, "SUBMITTED", 2, 0L);
    assertAttachment(newAttachmentId, "ATTACHED", nextId);
    assertAssignment("IN_REVIEW", 3L);
    assertSubmissionNotifications(firstId);
    assertRecipients(firstId, "REPORT_REJECTED", SUBMITTER);
    assertSubmissionNotifications(nextId);
    assertThat(reportCount()).isEqualTo(2L);
    assertThat(notificationCount()).isEqualTo(7L);
  }

  @Test
  void staleAssignmentVersionDoesNotCreateReportOrNotification() {
    deny(ReportErrorCode.STATE_CONFLICT, () -> submitAs(SUBMITTER, TENANT, attachmentId, 99L));
    assertUntouchedSubmission();
  }

  @Test
  void otherStaffCannotSubmitForAssignedUser() {
    deny(TaskErrorCode.TASK_ACCESS_DENIED, () -> submitAs(OTHER_STAFF, TENANT, attachmentId, 0L));
    assertUntouchedSubmission();
  }

  @Test
  void otherTenantCannotSubmitForAssignment() {
    deny(TaskErrorCode.TASK_NOT_FOUND, () -> submitAs(OTHER_TENANT_HQ, 2L, attachmentId, 0L));
    assertUntouchedSubmission();
  }

  @Test
  void attachmentOwnedByAnotherUserDoesNotCreateNotification() {
    Long foreign = createAttachment(OTHER_STAFF);
    deny(ReportErrorCode.FORBIDDEN, () -> submitAs(SUBMITTER, TENANT, foreign, 0L));
    assertAttachment(foreign, "STAGED", null);
    assertUntouchedSubmission();
  }

  @Test
  void repeatedSubmissionDoesNotDuplicateNotifications() {
    ReportSubmitResponse submitted = submit();
    Long reportId = Long.valueOf(submitted.id());
    deny(ReportErrorCode.STATE_CONFLICT, () -> submitAs(SUBMITTER, TENANT, attachmentId, 0L));

    assertPendingReview(reportId);
  }

  @Test
  void staleReviewVersionDoesNotNotify() {
    Long reportId = Long.valueOf(submit().id());
    deny(ReportErrorCode.STATE_CONFLICT, () -> approve(HQ, TENANT, reportId, 99L));
    assertPendingReview(reportId);
  }

  @Test
  void staffCannotReviewReport() {
    Long reportId = Long.valueOf(submit().id());
    deny(ReportErrorCode.FORBIDDEN, () -> reject(OTHER_STAFF, TENANT, reportId, 0L));
    assertPendingReview(reportId);
  }

  @Test
  void otherBranchManagerCannotReviewReport() {
    Long reportId = Long.valueOf(submit().id());
    deny(
        TaskErrorCode.TASK_ACCESS_DENIED,
        () -> approve(OTHER_BRANCH_MANAGER, TENANT, reportId, 0L));
    assertPendingReview(reportId);
  }

  @Test
  void otherTenantAdminCannotReviewReport() {
    Long reportId = Long.valueOf(submit().id());
    deny(ReportErrorCode.NOT_FOUND, () -> approve(OTHER_TENANT_HQ, 2L, reportId, 0L));
    assertPendingReview(reportId);
  }

  @Test
  void repeatedReviewDoesNotCreateAnotherNotification() {
    Long reportId = Long.valueOf(submit().id());
    approve(HQ, TENANT, reportId, 0L);
    deny(ReportErrorCode.STATE_CONFLICT, () -> reject(MANAGER, TENANT, reportId, 0L));

    assertReport(reportId, "APPROVED", 1, 1L);
    assertAssignment("APPROVED", 2L);
    assertSubmissionNotifications(reportId);
    assertRecipients(reportId, "REPORT_APPROVED", SUBMITTER);
    assertThat(notificationCount()).isEqualTo(4L);
  }

  @Test
  void outerRollbackRestoresReportAssignmentAttachmentAndNotifications() {
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              Long reportId = Long.valueOf(submit().id());
              assertPendingReview(reportId);
              assertAttachment(attachmentId, "ATTACHED", reportId);
              status.setRollbackOnly();
            });
    assertUntouchedSubmission();
  }

  @Test
  void outerReviewRollbackPreservesSubmittedReportAndOriginalNotifications() {
    Long reportId = Long.valueOf(submit().id());
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              approve(HQ, TENANT, reportId, 0L);
              assertReport(reportId, "APPROVED", 1, 1L);
              assertAssignment("APPROVED", 2L);
              assertRecipients(reportId, "REPORT_APPROVED", SUBMITTER);
              assertThat(notificationCount()).isEqualTo(4L);
              status.setRollbackOnly();
            });
    assertPendingReview(reportId);
    assertAttachment(attachmentId, "ATTACHED", reportId);
  }

  @Test
  void notificationInsertFailureRollsBackSubmission() {
    failNotificationInsert();
    try {
      assertThatThrownBy(this::submit)
          .isInstanceOf(DataIntegrityViolationException.class)
          .hasStackTraceContaining(FAILURE_MESSAGE);
      assertUntouchedSubmission();
    } finally {
      dropFailureTrigger();
    }
  }

  @Test
  void notificationInsertFailureRollsBackRejection() {
    Long reportId = Long.valueOf(submit().id());
    failNotificationInsert();
    try {
      assertThatThrownBy(() -> reject(HQ, TENANT, reportId, 0L))
          .isInstanceOf(DataIntegrityViolationException.class)
          .hasStackTraceContaining(FAILURE_MESSAGE);
      assertPendingReview(reportId);
      assertThat(
              jdbc.queryForObject(
                  "SELECT rejection_reason FROM reports WHERE id = ?", String.class, reportId))
          .isNull();
    } finally {
      dropFailureTrigger();
    }
  }

  @Test
  void concurrentSubmissionsWithSameVersionCreateOneReportAndNotificationSet() throws Exception {
    var executor = Executors.newFixedThreadPool(2);
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try {
      var first = executor.submit(() -> race(ready, start, this::submit));
      var second = executor.submit(() -> race(ready, start, this::submit));
      assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      ReportSubmitResponse a = first.get(60, TimeUnit.SECONDS);
      ReportSubmitResponse b = second.get(60, TimeUnit.SECONDS);
      assertThat((a == null) != (b == null)).isTrue();
      ReportSubmitResponse winner = a != null ? a : b;
      Long reportId = Long.valueOf(winner.id());
      assertPendingReview(reportId);
      assertAttachment(attachmentId, "ATTACHED", reportId);
    } finally {
      start.countDown();
      executor.shutdownNow();
      assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  void concurrentApprovalAndRejectionCreateOnlyWinningNotification() throws Exception {
    Long reportId = Long.valueOf(submit().id());
    var executor = Executors.newFixedThreadPool(2);
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try {
      var first =
          executor.submit(() -> race(ready, start, () -> approve(HQ, TENANT, reportId, 0L)));
      var second =
          executor.submit(() -> race(ready, start, () -> reject(MANAGER, TENANT, reportId, 0L)));
      assertThat(ready.await(20, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      ReviewResponse a = first.get(60, TimeUnit.SECONDS);
      ReviewResponse b = second.get(60, TimeUnit.SECONDS);
      assertThat((a == null) != (b == null)).isTrue();
      String winningStatus = a != null ? "APPROVED" : "REJECTED";
      assertReport(reportId, winningStatus, 1, 1L);
      assertAssignment(winningStatus, 2L);
      assertSubmissionNotifications(reportId);
      assertRecipients(reportId, "REPORT_" + winningStatus, SUBMITTER);
      assertThat(notificationCount()).isEqualTo(4L);
    } finally {
      start.countDown();
      executor.shutdownNow();
      assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  void suspendedSubmitterDoesNotReceiveReviewNotification() {
    Long reportId = Long.valueOf(submit().id());
    jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", SUBMITTER);
    approve(HQ, TENANT, reportId, 0L);

    assertReport(reportId, "APPROVED", 1, 1L);
    assertAssignment("APPROVED", 2L);
    assertSubmissionNotifications(reportId);
    assertThat(notificationCount()).isEqualTo(3L);
  }

  @Test
  void inactiveSubmitterMembershipDoesNotReceiveReviewNotification() {
    Long reportId = Long.valueOf(submit().id());
    jdbc.update(
        "UPDATE tenant_memberships SET status = 'INACTIVE', ended_at = UTC_TIMESTAMP(6) WHERE id = ?",
        SUBMITTER_MEMBERSHIP);
    reject(HQ, TENANT, reportId, 0L);

    assertReport(reportId, "REJECTED", 1, 1L);
    assertAssignment("REJECTED", 2L);
    assertSubmissionNotifications(reportId);
    assertThat(notificationCount()).isEqualTo(3L);
  }

  private ReportSubmitResponse submit() {
    return submitAs(SUBMITTER, TENANT, attachmentId, 0L);
  }

  private ReportSubmitResponse submitAs(Long user, Long tenant, Long attachment, Long version) {
    return asUser(
        user,
        tenant,
        () ->
            reportService.submit(
                assignmentId,
                new ReportSubmitRequest("Work complete", List.of(attachment.toString()), version)));
  }

  private ReviewResponse approve(Long user, Long tenant, Long reportId, Long version) {
    return asUser(
        user, tenant, () -> reviewService.approve(reportId, new ReportApproveRequest(version)));
  }

  private ReviewResponse reject(Long user, Long tenant, Long reportId, Long version) {
    return asUser(
        user,
        tenant,
        () -> reviewService.reject(reportId, new ReportRejectRequest("Please revise", version)));
  }

  private <T> T asUser(Long user, Long tenant, Supplier<T> action) {
    var context = SecurityContextHolder.createEmptyContext();
    var principal =
        new AuthenticatedUser(
            user,
            "user" + user + "@example.com",
            "User " + user,
            UserStatus.ACTIVE,
            TenantContext.tenant(tenant));
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    SecurityContextHolder.setContext(context);
    try {
      return action.get();
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  private <T> T race(CountDownLatch ready, CountDownLatch start, Supplier<T> action)
      throws InterruptedException {
    ready.countDown();
    assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
    try {
      return action.get();
    } catch (BusinessException error) {
      assertThat(error.getErrorCode()).isEqualTo(ReportErrorCode.STATE_CONFLICT);
      return null;
    }
  }

  private void deny(ErrorCode expected, Runnable action) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            BusinessException.class, error -> assertThat(error.getErrorCode()).isEqualTo(expected));
  }

  private void assertUntouchedSubmission() {
    assertAssignment("ASSIGNED", 0L);
    assertAttachment(attachmentId, "STAGED", null);
    assertThat(reportCount()).isZero();
    assertThat(notificationCount()).isZero();
  }

  private void assertPendingReview(Long reportId) {
    assertReport(reportId, "SUBMITTED", 1, 0L);
    assertAssignment("IN_REVIEW", 1L);
    assertSubmissionNotifications(reportId);
    assertThat(reportCount()).isEqualTo(1L);
    assertThat(notificationCount()).isEqualTo(3L);
  }

  private void assertSubmissionNotifications(Long reportId) {
    assertRecipients(reportId, "REPORT_SUBMITTED", HQ, MANAGER, OVERLAPPING_ADMIN);
  }

  private void assertRecipients(Long reportId, String event, Long... expected) {
    assertThat(
            jdbc.queryForList(
                """
        SELECT recipient_user_id FROM notifications
        WHERE tenant_id = ? AND assignment_id = ? AND report_id = ?
          AND event_type = ? AND event_key = ? AND read_at IS NULL
        ORDER BY recipient_user_id
        """,
                Long.class,
                TENANT,
                assignmentId,
                reportId,
                event,
                event + ":" + reportId))
        .containsExactly(expected);
  }

  private void assertReport(Long reportId, String status, int revision, Long version) {
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM reports WHERE tenant_id = ? AND assignment_id = ? AND id = ?",
                String.class,
                TENANT,
                assignmentId,
                reportId))
        .isEqualTo(status);
    assertThat(
            jdbc.queryForObject(
                "SELECT revision_no FROM reports WHERE id = ?", Integer.class, reportId))
        .isEqualTo(revision);
    assertThat(
            jdbc.queryForObject("SELECT version FROM reports WHERE id = ?", Long.class, reportId))
        .isEqualTo(version);
    assertThat(
            jdbc.queryForObject(
                "SELECT submitted_by FROM reports WHERE id = ?", Long.class, reportId))
        .isEqualTo(SUBMITTER);
  }

  private void assertAssignment(String status, Long version) {
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM task_assignments WHERE tenant_id = ? AND id = ?",
                String.class,
                TENANT,
                assignmentId))
        .isEqualTo(status);
    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM task_assignments WHERE tenant_id = ? AND id = ?",
                Long.class,
                TENANT,
                assignmentId))
        .isEqualTo(version);
  }

  private void assertAttachment(Long id, String status, Long reportId) {
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM report_attachments WHERE id = ?", String.class, id))
        .isEqualTo(status);
    assertThat(
            jdbc.queryForObject(
                "SELECT report_id FROM report_attachments WHERE id = ?", Long.class, id))
        .isEqualTo(reportId);
  }

  private Long reportCount() {
    return jdbc.queryForObject("SELECT COUNT(*) FROM reports", Long.class);
  }

  private Long notificationCount() {
    return jdbc.queryForObject("SELECT COUNT(*) FROM notifications", Long.class);
  }

  private Long createAttachment(Long userId) {
    return attachmentRepository
        .saveAndFlush(
            ReportAttachment.createStaged(
                TENANT,
                assignmentId,
                userId,
                UUID.randomUUID().toString(),
                "photo.jpg",
                "image/jpeg",
                1024L,
                LocalDateTime.now(ZoneOffset.UTC).plusHours(1)))
        .getId();
  }

  private void failNotificationInsert() {
    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    jdbc.execute(
        "CREATE TRIGGER test_report_notification_failure BEFORE INSERT ON notifications FOR EACH ROW SIGNAL SQLSTATE '23000' SET MESSAGE_TEXT = '"
            + FAILURE_MESSAGE
            + "'");
  }

  private void dropFailureTrigger() {
    jdbc.execute("DROP TRIGGER IF EXISTS test_report_notification_failure");
  }

  private void insertTestData() {
    for (long id = 1; id <= 10; id++) {
      jdbc.update(
          """
          INSERT INTO users
            (id, email, display_name, status, email_verified_at, created_at, updated_at)
          VALUES (?, ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
          """,
          id,
          "user" + id + "@example.com",
          "User " + id,
          id == 8 ? "SUSPENDED" : "ACTIVE");
    }

    jdbc.update(
        """
        INSERT INTO tenants (id, name, created_at, updated_at)
        VALUES (1, 'Report tenant', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
               (2, 'Other tenant', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """);
    jdbc.update(
        """
        INSERT INTO branches (id, tenant_id, name, address, status, created_at, updated_at)
        VALUES (101, 1, 'Target branch', 'Seoul', 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
               (102, 1, 'Other branch', 'Busan', 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
               (201, 2, 'Other tenant branch', 'Daegu', 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """);

    jdbc.update(
        """
        INSERT INTO tenant_memberships
          (id, tenant_id, user_id, role, status, joined_at, ended_at, created_at, updated_at)
        VALUES
          (10, 1, 1, 'HQ_ADMIN', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (20, 1, 2, 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (30, 1, 3, 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (40, 2, 4, 'HQ_ADMIN', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (50, 1, 5, 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (60, 1, 6, 'HQ_ADMIN', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (70, 1, 7, 'HQ_ADMIN', 'INACTIVE', UTC_TIMESTAMP(6) - INTERVAL 1 DAY, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (80, 1, 8, 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (90, 1, 9, 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (100, 1, 10, 'MEMBER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """);

    jdbc.update(
        """
        INSERT INTO branch_memberships
          (tenant_id, branch_id, tenant_membership_id, role, status, assigned_at, unassigned_at,
           created_at, updated_at)
        VALUES
          (1, 101, 20, 'STAFF', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (1, 101, 30, 'MANAGER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (1, 102, 50, 'MANAGER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (1, 101, 60, 'MANAGER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (1, 101, 80, 'MANAGER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (1, 101, 90, 'STAFF', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (1, 101, 100, 'MANAGER', 'INACTIVE', UTC_TIMESTAMP(6) - INTERVAL 1 DAY,
            UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
          (2, 201, 40, 'MANAGER', 'ACTIVE', UTC_TIMESTAMP(6), NULL, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """);
  }

  private void deleteTestData() {
    jdbc.update("DELETE FROM notifications");
    jdbc.update("DELETE FROM report_attachments");
    jdbc.update("DELETE FROM reports");
    jdbc.update("DELETE FROM task_assignments");
    jdbc.update("DELETE FROM tasks");
    jdbc.update("DELETE FROM branch_memberships");
    jdbc.update("DELETE FROM branches");
    jdbc.update("DELETE FROM tenant_memberships");
    jdbc.update("DELETE FROM tenants");
    jdbc.update("DELETE FROM users");
  }
}
