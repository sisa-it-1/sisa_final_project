package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.service.MembershipAccessService;
import com.sisa.domain.task.api.AssignmentAccess;
import com.sisa.domain.task.api.AssignmentMutationAccess;
import com.sisa.domain.task.api.AssignmentTransitions;
import com.sisa.domain.task.dto.AssigneeUpdateRequest;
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
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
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
  AssignmentTransitionService.class,
  AssignmentService.class
})
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AssignmentTransitionServiceIntegrationTest {

  @Container
  static final MySQLContainer mysql =
      new MySQLContainer(DockerImageName.parse("mysql:8.4"))
          .withDatabaseName("sisa_assignment_transition_test")
          .withUsername("test")
          .withPassword("test");

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", mysql::getJdbcUrl);
    registry.add("spring.datasource.username", mysql::getUsername);
    registry.add("spring.datasource.password", mysql::getPassword);
    registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
  }

  @Autowired private AssignmentTransitions assignmentTransitions;
  @Autowired private AssignmentService assignmentService;

  @MockitoBean private NotificationCreationService notificationCreationService;
  @Autowired private AssignmentAccess assignmentAccess;
  @Autowired private AssignmentMutationAccess assignmentMutationAccess;
  @Autowired private TaskRepository taskRepository;
  @Autowired private TaskAssignmentRepository taskAssignmentRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private PlatformTransactionManager transactionManager;

  private Task savedTask;
  private TaskAssignment savedAssignment;

  @BeforeEach
  void setUp() {
    deleteTestData();
    insertTestData();

    LocalDateTime now = LocalDateTime.now();

    savedTask =
        Task.create(1L, 1L, "T07 transition test", "MySQL integration test", now.plusDays(7));

    savedTask.publish(now);
    savedTask = taskRepository.saveAndFlush(savedTask);

    savedAssignment =
        taskAssignmentRepository.saveAndFlush(
            TaskAssignment.create(1L, savedTask.getId(), 101L, 2L, 1L, now));
  }

  private AssignmentActor staffActor() {
    return new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));
  }

  private AssignmentActor otherStaffActor() {
    return new AssignmentActor(6L, 1L, 60L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));
  }

  private AssignmentActor hqActor() {
    return new AssignmentActor(1L, 1L, 1L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());
  }

  private AssignmentActor managerActor() {
    return new AssignmentActor(
        6L, 1L, 60L, TaskRole.BRANCH_MANAGER, Set.of(101L), Set.of(), Set.of(101L));
  }

  private void promoteManager() {
    jdbcTemplate.update(
        "UPDATE branch_memberships SET role = 'MANAGER' "
            + "WHERE tenant_id = 1 AND branch_id = 101 "
            + "AND tenant_membership_id = 60");
  }

  private TaskAssignment reloadAssignment() {
    return taskAssignmentRepository.findByTenantIdAndId(1L, savedAssignment.getId()).orElseThrow();
  }

  private void transition(
      AssignmentActor actor,
      TaskAssignmentStatus expected,
      TaskAssignmentStatus next,
      Long version) {

    assignmentTransitions.transition(actor, savedAssignment.getId(), expected, next, version);
  }

  private void submit() {
    transition(
        staffActor(),
        TaskAssignmentStatus.ASSIGNED,
        TaskAssignmentStatus.IN_REVIEW,
        reloadAssignment().getVersion());
  }

  private void assertPersisted(TaskAssignmentStatus status, long version) {

    TaskAssignment current = reloadAssignment();

    assertThat(current.getStatus()).isEqualTo(status);
    assertThat(current.getVersion()).isEqualTo(version);
    assertThat(current.getTaskId()).isEqualTo(savedTask.getId());
    assertThat(current.getTenantId()).isEqualTo(1L);
    assertThat(current.getBranchId()).isEqualTo(101L);
  }

  private void assertDenied(
      AssignmentActor actor,
      TaskAssignmentStatus expected,
      TaskAssignmentStatus next,
      Long version,
      ErrorCode errorCode) {

    TaskAssignment before = reloadAssignment();

    assertThatThrownBy(() -> transition(actor, expected, next, version))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(errorCode));

    TaskAssignment after = reloadAssignment();

    assertThat(after.getStatus()).isEqualTo(before.getStatus());
    assertThat(after.getVersion()).isEqualTo(before.getVersion());
    assertThat(after.getTenantMembershipId()).isEqualTo(before.getTenantMembershipId());
  }

  @Test
  void submitAssignedTask() {
    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);

    submit();

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
    assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(2L);
  }

  @Test
  void submitBranchWideTask() {
    TaskAssignment assignment = reloadAssignment();
    assignment.changeAssignee(null);
    taskAssignmentRepository.saveAndFlush(assignment);

    long beforeVersion = reloadAssignment().getVersion();

    transition(
        otherStaffActor(),
        TaskAssignmentStatus.ASSIGNED,
        TaskAssignmentStatus.IN_REVIEW,
        beforeVersion);

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, beforeVersion + 1);

    assertThat(reloadAssignment().getTenantMembershipId()).isNull();
  }

  @Test
  void approveSubmittedTask() {
    submit();

    transition(hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 1L);

    assertPersisted(TaskAssignmentStatus.APPROVED, 2L);
  }

  @Test
  void rejectAndResubmitTask() {
    submit();

    transition(hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.REJECTED, 1L);

    assertPersisted(TaskAssignmentStatus.REJECTED, 2L);

    transition(staffActor(), TaskAssignmentStatus.REJECTED, TaskAssignmentStatus.IN_REVIEW, 2L);

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 3L);

    transition(hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 3L);

    assertPersisted(TaskAssignmentStatus.APPROVED, 4L);
  }

  @Test
  void branchManagerCanApprove() {
    promoteManager();
    submit();

    transition(managerActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 1L);

    assertPersisted(TaskAssignmentStatus.APPROVED, 2L);
  }

  @Test
  void staleVersionIsRejected() {
    submit();

    assertDenied(
        hqActor(),
        TaskAssignmentStatus.IN_REVIEW,
        TaskAssignmentStatus.APPROVED,
        0L,
        TaskErrorCode.TASK_VERSION_CONFLICT);

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
  }

  @Test
  void invalidStatusIsRejected() {
    assertDenied(
        hqActor(),
        TaskAssignmentStatus.IN_REVIEW,
        TaskAssignmentStatus.APPROVED,
        0L,
        TaskErrorCode.TASK_INVALID_STATUS);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void unauthorizedStaffCannotSubmit() {
    assertDenied(
        otherStaffActor(),
        TaskAssignmentStatus.ASSIGNED,
        TaskAssignmentStatus.IN_REVIEW,
        99L,
        TaskErrorCode.TASK_ACCESS_DENIED);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void crossTenantTransitionIsRejected() {
    AssignmentActor foreignActor =
        new AssignmentActor(4L, 2L, 4L, TaskRole.STAFF, Set.of(), Set.of(201L), Set.of(201L));

    assertDenied(
        foreignActor,
        TaskAssignmentStatus.ASSIGNED,
        TaskAssignmentStatus.IN_REVIEW,
        0L,
        TaskErrorCode.TASK_NOT_FOUND);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void inactiveMembershipCannotSubmit() {
    jdbcTemplate.update(
        "UPDATE branch_memberships "
            + "SET status = 'INACTIVE', unassigned_at = NOW() "
            + "WHERE tenant_id = 1 AND branch_id = 101 "
            + "AND tenant_membership_id = 2");

    assertDenied(
        staffActor(),
        TaskAssignmentStatus.ASSIGNED,
        TaskAssignmentStatus.IN_REVIEW,
        99L,
        OrganizationErrorCode.MEMBERSHIP_REQUIRED);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void reviewEligibilityReflectsDatabaseState() {
    assertThat(assignmentAccess.requireAccessible(hqActor(), savedAssignment.getId()).canReview())
        .isFalse();

    submit();

    assertThat(assignmentAccess.requireAccessible(hqActor(), savedAssignment.getId()).canReview())
        .isTrue();

    assertThat(
            assignmentAccess.requireAccessible(staffActor(), savedAssignment.getId()).canReview())
        .isFalse();

    transition(hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 1L);

    assertThat(assignmentAccess.requireAccessible(hqActor(), savedAssignment.getId()).canReview())
        .isFalse();
  }

  @Test
  void revokedReviewerPermissionIsRejected() {
    promoteManager();
    submit();

    AssignmentActor actor = managerActor();

    assertThat(assignmentAccess.requireAccessible(actor, savedAssignment.getId()).canReview())
        .isTrue();

    jdbcTemplate.update(
        "UPDATE branch_memberships SET role = 'STAFF' "
            + "WHERE tenant_id = 1 AND branch_id = 101 "
            + "AND tenant_membership_id = 60");

    assertThat(assignmentAccess.requireAccessible(actor, savedAssignment.getId()).canReview())
        .isFalse();

    assertDenied(
        actor,
        TaskAssignmentStatus.IN_REVIEW,
        TaskAssignmentStatus.APPROVED,
        99L,
        OrganizationErrorCode.FORBIDDEN);

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
  }

  @Test
  void concurrentSubmissionsAllowOnlyOneSuccess() throws Exception {
    List<TransitionOutcome> outcomes =
        race(
            () ->
                attemptTransition(
                    staffActor(),
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    0L),
            () ->
                attemptTransition(
                    staffActor(),
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    0L));

    assertSingleSuccessfulTransition(outcomes);

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
  }

  @Test
  void concurrentApprovalsAllowOnlyOneSuccess() throws Exception {
    submit();

    List<TransitionOutcome> outcomes =
        race(
            () ->
                attemptTransition(
                    hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 1L),
            () ->
                attemptTransition(
                    hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 1L));

    assertSingleSuccessfulTransition(outcomes);

    assertPersisted(TaskAssignmentStatus.APPROVED, 2L);
  }

  @Test
  void concurrentApprovalAndRejectionAllowOnlyOneSuccess() throws Exception {

    submit();

    List<TransitionOutcome> outcomes =
        race(
            () ->
                attemptTransition(
                    hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 1L),
            () ->
                attemptTransition(
                    hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.REJECTED, 1L));

    assertSingleSuccessfulTransition(outcomes);

    TaskAssignmentStatus expectedStatus =
        outcomes.get(0).success() ? TaskAssignmentStatus.APPROVED : TaskAssignmentStatus.REJECTED;

    assertPersisted(expectedStatus, 2L);
  }

  @Test
  void transitionWaitsForParentTaskWriteLock() throws Exception {
    assertTransitionWaitsForLock(
        () -> taskRepository.findForUpdate(1L, savedTask.getId()).orElseThrow());
  }

  @Test
  void transitionWaitsForAssignmentWriteLock() throws Exception {
    assertTransitionWaitsForLock(
        () -> {
          taskRepository.findForUpdate(1L, savedTask.getId()).orElseThrow();

          taskAssignmentRepository.findForUpdate(1L, savedAssignment.getId()).orElseThrow();
        });
  }

  private record TransitionOutcome(boolean success, ErrorCode errorCode) {}

  private TransitionOutcome attemptTransition(
      AssignmentActor actor,
      TaskAssignmentStatus expected,
      TaskAssignmentStatus next,
      Long version) {

    try {
      transition(actor, expected, next, version);
      return new TransitionOutcome(true, null);
    } catch (BusinessException exception) {
      return new TransitionOutcome(false, exception.getErrorCode());
    }
  }

  private void assertSingleSuccessfulTransition(List<TransitionOutcome> outcomes) {

    assertThat(outcomes).hasSize(2);

    assertThat(outcomes).filteredOn(TransitionOutcome::success).hasSize(1);

    assertThat(outcomes)
        .filteredOn(outcome -> !outcome.success())
        .singleElement()
        .satisfies(
            outcome ->
                assertThat(outcome.errorCode()).isEqualTo(TaskErrorCode.TASK_VERSION_CONFLICT));
  }

  private List<TransitionOutcome> race(
      Callable<TransitionOutcome> first, Callable<TransitionOutcome> second) throws Exception {

    ExecutorService executor = Executors.newFixedThreadPool(2);

    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);

    try {
      Future<TransitionOutcome> firstFuture =
          executor.submit(
              () -> {
                ready.countDown();
                awaitLatch(start);
                return first.call();
              });

      Future<TransitionOutcome> secondFuture =
          executor.submit(
              () -> {
                ready.countDown();
                awaitLatch(start);
                return second.call();
              });

      awaitLatch(ready);
      start.countDown();

      return List.of(firstFuture.get(15, TimeUnit.SECONDS), secondFuture.get(15, TimeUnit.SECONDS));

    } finally {
      start.countDown();
      shutdownExecutor(executor);
    }
  }

  private void assertTransitionWaitsForLock(Runnable acquireLock) throws Exception {

    ExecutorService executor = Executors.newFixedThreadPool(2);

    CountDownLatch lockAcquired = new CountDownLatch(1);
    CountDownLatch releaseLock = new CountDownLatch(1);
    CountDownLatch transitionStarted = new CountDownLatch(1);

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    try {
      Future<?> holder =
          executor.submit(
              () ->
                  transaction.executeWithoutResult(
                      status -> {
                        acquireLock.run();
                        lockAcquired.countDown();
                        awaitLatch(releaseLock);
                      }));

      awaitLatch(lockAcquired);

      Future<TransitionOutcome> contender =
          executor.submit(
              () -> {
                transitionStarted.countDown();

                return attemptTransition(
                    staffActor(),
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    0L);
              });

      awaitLatch(transitionStarted);

      assertThatThrownBy(() -> contender.get(500, TimeUnit.MILLISECONDS))
          .isInstanceOf(TimeoutException.class);

      releaseLock.countDown();

      holder.get(15, TimeUnit.SECONDS);

      TransitionOutcome result = contender.get(15, TimeUnit.SECONDS);

      assertThat(result.success()).isTrue();
      assertThat(result.errorCode()).isNull();

      assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);

    } finally {
      releaseLock.countDown();
      shutdownExecutor(executor);
    }
  }

  private static void awaitLatch(CountDownLatch latch) {
    try {
      if (!latch.await(15, TimeUnit.SECONDS)) {
        throw new AssertionError("Timed out waiting for test latch");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new AssertionError("Interrupted while waiting for test latch", exception);
    }
  }

  private static void shutdownExecutor(ExecutorService executor) {

    executor.shutdownNow();

    try {
      if (!executor.awaitTermination(20, TimeUnit.SECONDS)) {
        throw new AssertionError("Concurrent test executor did not terminate");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new AssertionError("Interrupted during executor shutdown", exception);
    }
  }

  @Test
  void reassignmentPreventsPreviousAssigneeSubmission() {
    var response =
        assignmentService.changeAssignee(
            hqActor(), savedAssignment.getId(), assigneeRequest(60L, 0L));

    assertThat(response.assigneeMembershipId()).isEqualTo(60L);
    assertThat(response.version()).isEqualTo(1L);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 1L);

    assertDenied(
        staffActor(),
        TaskAssignmentStatus.ASSIGNED,
        TaskAssignmentStatus.IN_REVIEW,
        0L,
        TaskErrorCode.TASK_ACCESS_DENIED);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 1L);
    assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(60L);

    transition(
        otherStaffActor(), TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 1L);

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 2L);
    assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(60L);
  }

  @Test
  void submissionPreventsSubsequentReassignment() {
    submit();

    assertThatThrownBy(
            () ->
                assignmentService.changeAssignee(
                    hqActor(), savedAssignment.getId(), assigneeRequest(60L, 0L)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_INVALID_STATUS));

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
    assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(2L);
  }

  @Test
  void concurrentReassignmentAndSubmissionAllowOnlyOneSuccess() throws Exception {

    List<TransitionOutcome> outcomes =
        race(
            () -> attemptReassignment(60L, 0L),
            () ->
                attemptTransition(
                    staffActor(),
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    0L));

    assertThat(outcomes).filteredOn(TransitionOutcome::success).hasSize(1);

    TransitionOutcome reassignment = outcomes.get(0);
    TransitionOutcome submission = outcomes.get(1);

    if (reassignment.success()) {
      assertThat(reassignment.errorCode()).isNull();
      assertThat(submission.errorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED);

      assertPersisted(TaskAssignmentStatus.ASSIGNED, 1L);
      assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(60L);

    } else {
      assertThat(submission.success()).isTrue();
      assertThat(submission.errorCode()).isNull();
      assertThat(reassignment.errorCode()).isEqualTo(TaskErrorCode.TASK_INVALID_STATUS);

      assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
      assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(2L);
    }
  }

  @Test
  void concurrentBranchWideReassignmentAndSubmissionPreserveVersion() throws Exception {

    List<TransitionOutcome> outcomes =
        race(
            () -> attemptReassignment(null, 0L),
            () ->
                attemptTransition(
                    staffActor(),
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    0L));

    assertThat(outcomes).filteredOn(TransitionOutcome::success).hasSize(1);

    TransitionOutcome reassignment = outcomes.get(0);
    TransitionOutcome submission = outcomes.get(1);

    if (reassignment.success()) {
      assertThat(reassignment.errorCode()).isNull();
      assertThat(submission.errorCode()).isEqualTo(TaskErrorCode.TASK_VERSION_CONFLICT);

      assertPersisted(TaskAssignmentStatus.ASSIGNED, 1L);
      assertThat(reloadAssignment().getTenantMembershipId()).isNull();

      transition(staffActor(), TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 1L);

      assertPersisted(TaskAssignmentStatus.IN_REVIEW, 2L);
      assertThat(reloadAssignment().getTenantMembershipId()).isNull();

    } else {
      assertThat(submission.success()).isTrue();
      assertThat(submission.errorCode()).isNull();
      assertThat(reassignment.errorCode()).isEqualTo(TaskErrorCode.TASK_INVALID_STATUS);

      assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
      assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(2L);
    }
  }

  private AssigneeUpdateRequest assigneeRequest(Long membershipId, Long version) {

    AssigneeUpdateRequest request = new AssigneeUpdateRequest();
    request.setAssigneeMembershipId(membershipId);
    request.setVersion(version);
    return request;
  }

  private TransitionOutcome attemptReassignment(Long membershipId, Long version) {

    try {
      assignmentService.changeAssignee(
          hqActor(), savedAssignment.getId(), assigneeRequest(membershipId, version));

      return new TransitionOutcome(true, null);

    } catch (BusinessException exception) {
      return new TransitionOutcome(false, exception.getErrorCode());
    }
  }

  @Test
  void mutationAccessRequiresExistingSpringTransaction() {
    assertThatThrownBy(
            () ->
                assignmentMutationAccess.requireForMutation(staffActor(), savedAssignment.getId()))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void mutationAccessRejectsActualReadOnlyTransaction() {
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.setReadOnly(true);

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status ->
                        assignmentMutationAccess.requireForMutation(
                            staffActor(), savedAssignment.getId())))
        .isInstanceOf(IllegalStateException.class);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void transitionCommitsWithOuterTransaction() {
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.executeWithoutResult(
        status -> {
          var view =
              assignmentMutationAccess.requireForMutation(staffActor(), savedAssignment.getId());

          assertThat(view.status()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
          assertThat(view.version()).isEqualTo(0L);
          assertThat(view.canSubmit()).isTrue();

          transition(
              staffActor(), TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 0L);

          var updated =
              assignmentMutationAccess.requireForMutation(staffActor(), savedAssignment.getId());

          assertThat(updated.status()).isEqualTo(TaskAssignmentStatus.IN_REVIEW);
          assertThat(updated.version()).isEqualTo(1L);

          assertThat(status.isRollbackOnly()).isFalse();
        });

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
  }

  @Test
  void outerRollbackRestoresFlushedAssignmentStateAndVersion() {
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.executeWithoutResult(
        status -> {
          assignmentMutationAccess.requireForMutation(staffActor(), savedAssignment.getId());

          transition(
              staffActor(), TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 0L);

          var updated =
              assignmentMutationAccess.requireForMutation(staffActor(), savedAssignment.getId());

          assertThat(updated.status()).isEqualTo(TaskAssignmentStatus.IN_REVIEW);
          assertThat(updated.version()).isEqualTo(1L);

          status.setRollbackOnly();
        });

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
    assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(2L);

    submit();

    assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);
  }

  @Test
  void outerServiceFailureRollsBackFlushedTransition() {
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      assignmentMutationAccess.requireForMutation(
                          staffActor(), savedAssignment.getId());

                      transition(
                          staffActor(),
                          TaskAssignmentStatus.ASSIGNED,
                          TaskAssignmentStatus.IN_REVIEW,
                          0L);

                      var updated =
                          assignmentMutationAccess.requireForMutation(
                              staffActor(), savedAssignment.getId());

                      assertThat(updated.status()).isEqualTo(TaskAssignmentStatus.IN_REVIEW);
                      assertThat(updated.version()).isEqualTo(1L);

                      throw new IllegalStateException("Simulated downstream service failure");
                    }))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Simulated downstream service failure");

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
    assertThat(reloadAssignment().getTenantMembershipId()).isEqualTo(2L);
  }

  @Test
  void mutationAccessRetainsLocksUntilOuterTransactionCompletes() throws Exception {

    ExecutorService executor = Executors.newFixedThreadPool(2);

    CountDownLatch accessReturned = new CountDownLatch(1);
    CountDownLatch releaseTransaction = new CountDownLatch(1);
    CountDownLatch contenderStarted = new CountDownLatch(1);

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    try {
      Future<?> holder =
          executor.submit(
              () ->
                  transaction.executeWithoutResult(
                      status -> {
                        var view =
                            assignmentMutationAccess.requireForMutation(
                                staffActor(), savedAssignment.getId());

                        assertThat(view.version()).isEqualTo(0L);
                        accessReturned.countDown();

                        awaitLatch(releaseTransaction);
                      }));

      awaitLatch(accessReturned);

      Future<TransitionOutcome> contender =
          executor.submit(
              () -> {
                contenderStarted.countDown();

                return attemptTransition(
                    staffActor(),
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    0L);
              });

      awaitLatch(contenderStarted);

      assertThatThrownBy(() -> contender.get(500, TimeUnit.MILLISECONDS))
          .isInstanceOf(TimeoutException.class);

      releaseTransaction.countDown();

      holder.get(15, TimeUnit.SECONDS);

      TransitionOutcome result = contender.get(15, TimeUnit.SECONDS);

      assertThat(result.success()).isTrue();
      assertThat(result.errorCode()).isNull();

      assertPersisted(TaskAssignmentStatus.IN_REVIEW, 1L);

    } finally {
      releaseTransaction.countDown();
      shutdownExecutor(executor);
    }
  }

  @Test
  void deniedReviewEligibilityDoesNotMarkOuterTransactionRollbackOnly() {
    promoteManager();
    submit();

    // Keep the actor's previous manager context while
    // changing the current database permission to STAFF.
    AssignmentActor previousManager = managerActor();

    jdbcTemplate.update(
        "UPDATE branch_memberships SET role = 'STAFF' "
            + "WHERE tenant_id = 1 AND branch_id = 101 "
            + "AND tenant_membership_id = 60");

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.executeWithoutResult(
        status -> {
          var view =
              assignmentMutationAccess.requireForMutation(previousManager, savedAssignment.getId());

          assertThat(view.status()).isEqualTo(TaskAssignmentStatus.IN_REVIEW);
          assertThat(view.canReview()).isFalse();
          assertThat(status.isRollbackOnly()).isFalse();

          transition(hqActor(), TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 1L);

          assertThat(status.isRollbackOnly()).isFalse();
        });

    assertPersisted(TaskAssignmentStatus.APPROVED, 2L);
  }

  @Test
  void mutationAccessPreservesTenantIsolationInOuterTransaction() {
    AssignmentActor foreignActor =
        new AssignmentActor(4L, 2L, 4L, TaskRole.STAFF, Set.of(), Set.of(201L), Set.of(201L));

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status ->
                        assignmentMutationAccess.requireForMutation(
                            foreignActor, savedAssignment.getId())))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_NOT_FOUND));

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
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

  @Autowired
  private com.sisa.domain.task.api.AssignmentAttachmentCleanupAccess attachmentCleanupAccess;

  @Test
  void cleanupLockRequiresExistingTransaction() {

    assertThatThrownBy(
            () -> attachmentCleanupAccess.lockForAttachmentCleanup(1L, savedAssignment.getId()))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void cleanupLockRejectsReadOnlyTransaction() {

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.setReadOnly(true);

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status ->
                        attachmentCleanupAccess.lockForAttachmentCleanup(
                            1L, savedAssignment.getId())))
        .isInstanceOf(IllegalStateException.class);

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void cleanupLockRejectsForeignTenant() {

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status ->
                        attachmentCleanupAccess.lockForAttachmentCleanup(
                            2L, savedAssignment.getId())))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_NOT_FOUND));

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void cleanupLockRejectsInvalidIdentifiers() {

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status ->
                        attachmentCleanupAccess.lockForAttachmentCleanup(
                            0L, savedAssignment.getId())))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> attachmentCleanupAccess.lockForAttachmentCleanup(1L, 0L)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void cleanupLockDoesNotChangeAssignment() {

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    transaction.executeWithoutResult(
        status -> {
          attachmentCleanupAccess.lockForAttachmentCleanup(1L, savedAssignment.getId());

          assertThat(status.isRollbackOnly()).isFalse();

          assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
        });

    assertPersisted(TaskAssignmentStatus.ASSIGNED, 0L);
  }

  @Test
  void cleanupLockRetainsLocksUntilCallerCompletes() throws Exception {

    assertTransitionWaitsForLock(
        () -> attachmentCleanupAccess.lockForAttachmentCleanup(1L, savedAssignment.getId()));
  }
}
