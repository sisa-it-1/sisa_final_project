package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class AssignmentTransitionServiceTest {

  @Mock private TaskAssignmentRepository assignmentRepository;

  @Mock private TaskRepository taskRepository;

  @Mock private MembershipAccess membershipAccess;

  @InjectMocks private AssignmentTransitionService service;

  private Task task;
  private TaskAssignment assignment;

  @BeforeEach
  void setUp() {
    LocalDateTime now = LocalDateTime.now();

    task = Task.create(1L, 1L, "T07 test task", "T07 status transition test", now.plusDays(3));

    task.publish(now);

    assignment = TaskAssignment.create(1L, 10L, 101L, 2L, 1L, now);

    ReflectionTestUtils.setField(assignment, "version", 3L);

    lenient()
        .when(assignmentRepository.findTaskIdByTenantIdAndAssignmentId(1L, 100L))
        .thenReturn(Optional.of(10L));

    lenient().when(taskRepository.findForUpdate(1L, 10L)).thenReturn(Optional.of(task));

    lenient()
        .when(assignmentRepository.findForUpdate(1L, 100L))
        .thenReturn(Optional.of(assignment));

    lenient().when(taskRepository.findByTenantIdAndId(1L, 10L)).thenReturn(Optional.of(task));
  }

  @Test
  @DisplayName("Staff can submit assigned task")
  void staffCanSubmit() {
    AssignmentActor actor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));

    service.transition(
        actor, 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 3L);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.IN_REVIEW);

    verify(membershipAccess).requireBranch(2L, 1L, 101L, BranchAction.EXECUTE_TASK);
  }

  @Test
  @DisplayName("Another staff cannot submit the assignment")
  void anotherStaffCannotSubmit() {
    AssignmentActor actor =
        new AssignmentActor(3L, 1L, 3L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));

    assertThatThrownBy(
            () ->
                service.transition(
                    actor, 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 3L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }

  @Test
  @DisplayName("Branch manager can approve assignment")
  void managerCanApprove() {
    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);

    AssignmentActor actor =
        new AssignmentActor(
            4L, 1L, 4L, TaskRole.BRANCH_MANAGER, Set.of(101L), Set.of(), Set.of(101L));

    service.transition(
        actor, 100L, TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 3L);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.APPROVED);

    verify(membershipAccess).requireBranch(4L, 1L, 101L, BranchAction.REVIEW_TASK);
  }

  @Test
  @DisplayName("HQ admin can approve assignment")
  void hqAdminCanApprove() {
    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);

    AssignmentActor actor =
        new AssignmentActor(1L, 1L, 1L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

    service.transition(
        actor, 100L, TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 3L);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.APPROVED);

    verify(membershipAccess).requireBranch(1L, 1L, 101L, BranchAction.REVIEW_TASK);
  }

  @Test
  @DisplayName("Rejects version conflict")
  void rejectsVersionConflict() {
    AssignmentActor actor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));

    assertThatThrownBy(
            () ->
                service.transition(
                    actor, 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 2L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(TaskErrorCode.TASK_VERSION_CONFLICT));

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }

  @Test
  @DisplayName("Rejects invalid transition")
  void rejectsInvalidTransition() {
    AssignmentActor actor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));

    assertThatThrownBy(
            () ->
                service.transition(
                    actor, 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.APPROVED, 3L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_INVALID_STATUS));

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }

  private AssignmentActor hqReviewer() {
    return new AssignmentActor(1L, 1L, 1L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());
  }

  private AssignmentActor branchReviewer() {
    return new AssignmentActor(
        4L, 1L, 4L, TaskRole.BRANCH_MANAGER, Set.of(101L), Set.of(), Set.of(101L));
  }

  private AssignmentActor assignedStaff() {
    return new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));
  }

  private AssignmentActor otherStaff() {
    return new AssignmentActor(3L, 1L, 3L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));
  }

  private void mockAccessibleAssignment() {
    when(assignmentRepository.findByTenantIdAndId(1L, 100L)).thenReturn(Optional.of(assignment));
  }

  @ParameterizedTest
  @EnumSource(TaskAssignmentStatus.class)
  void reviewEligibilityDependsOnAssignmentStatus(TaskAssignmentStatus status) {

    mockAccessibleAssignment();
    assignment.changeStatus(status);

    if (status == TaskAssignmentStatus.IN_REVIEW) {
      when(membershipAccess.canAccessBranch(1L, 1L, 101L, BranchAction.REVIEW_TASK))
          .thenReturn(true);
    }

    assertThat(service.requireAccessible(hqReviewer(), 100L).canReview())
        .isEqualTo(status == TaskAssignmentStatus.IN_REVIEW);
  }

  @Test
  void branchManagerCanReviewWhenPermissionIsGranted() {
    mockAccessibleAssignment();
    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);

    when(membershipAccess.canAccessBranch(4L, 1L, 101L, BranchAction.REVIEW_TASK)).thenReturn(true);

    assertThat(service.requireAccessible(branchReviewer(), 100L).canReview()).isTrue();
  }

  @Test
  void reviewerWithoutCurrentPermissionCannotReview() {
    mockAccessibleAssignment();
    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);

    when(membershipAccess.canAccessBranch(4L, 1L, 101L, BranchAction.REVIEW_TASK))
        .thenReturn(false);

    assertThat(service.requireAccessible(branchReviewer(), 100L).canReview()).isFalse();
  }

  @Test
  void assignedStaffCanViewButCannotReview() {
    mockAccessibleAssignment();
    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);

    assertThat(service.requireAccessible(assignedStaff(), 100L).canReview()).isFalse();

    verify(membershipAccess, never()).canAccessBranch(2L, 1L, 101L, BranchAction.REVIEW_TASK);
  }

  @ParameterizedTest
  @EnumSource(
      value = TaskStatus.class,
      names = {"DRAFT", "CANCELLED"})
  void cannotReviewUnpublishedParentTask(TaskStatus status) {
    mockAccessibleAssignment();
    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);
    ReflectionTestUtils.setField(task, "status", status);

    assertThat(service.requireAccessible(hqReviewer(), 100L).canReview()).isFalse();

    verify(membershipAccess, never()).canAccessBranch(1L, 1L, 101L, BranchAction.REVIEW_TASK);
  }

  @Test
  void unauthorizedSubmitterCannotObserveVersionConflict() {
    assertThatThrownBy(
            () ->
                service.transition(
                    otherStaff(),
                    100L,
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    2L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);

    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void unauthorizedReviewerCannotObserveStatusConflict() {
    assertThatThrownBy(
            () ->
                service.transition(
                    assignedStaff(),
                    100L,
                    TaskAssignmentStatus.IN_REVIEW,
                    TaskAssignmentStatus.APPROVED,
                    3L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);

    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void unauthorizedReviewerCannotObserveBothConflicts() {
    assertThatThrownBy(
            () ->
                service.transition(
                    assignedStaff(),
                    100L,
                    TaskAssignmentStatus.IN_REVIEW,
                    TaskAssignmentStatus.APPROVED,
                    2L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void organizationPermissionDenialPrecedesPersistedConflicts() {
    ReflectionTestUtils.setField(task, "status", TaskStatus.DRAFT);

    doThrow(new BusinessException(OrganizationErrorCode.FORBIDDEN))
        .when(membershipAccess)
        .requireBranch(4L, 1L, 101L, BranchAction.REVIEW_TASK);

    assertThatThrownBy(
            () ->
                service.transition(
                    branchReviewer(),
                    100L,
                    TaskAssignmentStatus.IN_REVIEW,
                    TaskAssignmentStatus.APPROVED,
                    2L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));

    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void crossTenantAssignmentIsNotFound() {
    AssignmentActor foreignActor =
        new AssignmentActor(1L, 2L, 1L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

    when(assignmentRepository.findTaskIdByTenantIdAndAssignmentId(2L, 100L))
        .thenReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                service.transition(
                    foreignActor,
                    100L,
                    TaskAssignmentStatus.IN_REVIEW,
                    TaskAssignmentStatus.APPROVED,
                    3L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_NOT_FOUND));

    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void crossBranchManagerCannotReview() {
    AssignmentActor foreignManager =
        new AssignmentActor(
            4L, 1L, 4L, TaskRole.BRANCH_MANAGER, Set.of(999L), Set.of(), Set.of(999L));

    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);

    assertThatThrownBy(
            () ->
                service.transition(
                    foreignManager,
                    100L,
                    TaskAssignmentStatus.IN_REVIEW,
                    TaskAssignmentStatus.APPROVED,
                    3L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.IN_REVIEW);

    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void transitionLocksTaskBeforeAssignment() {
    service.transition(
        assignedStaff(), 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 3L);

    InOrder order = inOrder(assignmentRepository, taskRepository, membershipAccess);

    order.verify(assignmentRepository).findTaskIdByTenantIdAndAssignmentId(1L, 100L);

    order.verify(taskRepository).findForUpdate(1L, 10L);

    order.verify(assignmentRepository).findForUpdate(1L, 100L);

    order.verify(membershipAccess).requireBranch(2L, 1L, 101L, BranchAction.EXECUTE_TASK);

    order.verify(assignmentRepository).saveAndFlush(assignment);

    verify(taskRepository, never()).findByTenantIdAndId(1L, 10L);
  }

  @Test
  void missingParentTaskStopsBeforeAssignmentLock() {
    when(taskRepository.findForUpdate(1L, 10L)).thenReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                service.transition(
                    assignedStaff(),
                    100L,
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    3L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_NOT_FOUND));

    verify(assignmentRepository, never()).findForUpdate(1L, 100L);
    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void missingAssignmentAfterParentLockIsNotFound() {
    when(assignmentRepository.findForUpdate(1L, 100L)).thenReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                service.transition(
                    assignedStaff(),
                    100L,
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    3L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_NOT_FOUND));

    verify(taskRepository).findForUpdate(1L, 10L);
    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void changedParentRelationshipIsRejected() {
    ReflectionTestUtils.setField(assignment, "taskId", 999L);

    assertThatThrownBy(
            () ->
                service.transition(
                    assignedStaff(),
                    100L,
                    TaskAssignmentStatus.ASSIGNED,
                    TaskAssignmentStatus.IN_REVIEW,
                    3L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_NOT_FOUND));

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);

    verify(assignmentRepository, never()).saveAndFlush(any());
  }

  @Test
  void readOnlyAccessDoesNotAcquireWriteLocks() {
    mockAccessibleAssignment();

    service.requireAccessible(assignedStaff(), 100L);

    verify(taskRepository, never()).findForUpdate(1L, 10L);
    verify(assignmentRepository, never()).findForUpdate(1L, 100L);
    verify(assignmentRepository, never()).findTaskIdByTenantIdAndAssignmentId(1L, 100L);
  }

  @Test
  void mutationAccessRequiresActiveTransaction() {
    assertThatThrownBy(() -> service.requireForMutation(assignedStaff(), 100L))
        .isInstanceOf(IllegalStateException.class);

    verify(taskRepository, never()).findForUpdate(1L, 10L);
    verify(assignmentRepository, never()).findForUpdate(1L, 100L);
  }

  @Test
  void mutationAccessRejectsReadOnlyTransaction() {
    TransactionSynchronizationManager.setActualTransactionActive(true);
    TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);

    try {
      assertThatThrownBy(() -> service.requireForMutation(assignedStaff(), 100L))
          .isInstanceOf(IllegalStateException.class);

      verify(taskRepository, never()).findForUpdate(1L, 10L);
      verify(assignmentRepository, never()).findForUpdate(1L, 100L);
    } finally {
      TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
      TransactionSynchronizationManager.setActualTransactionActive(false);
    }
  }

  @Test
  void mutationAccessLocksTaskBeforeAssignmentWithoutChangingState() {
    TransactionSynchronizationManager.setActualTransactionActive(true);

    try {
      var view = service.requireForMutation(assignedStaff(), 100L);

      assertThat(view.status()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
      assertThat(view.version()).isEqualTo(3L);
      assertThat(view.canSubmit()).isTrue();
      assertThat(view.canReview()).isFalse();

      InOrder order = inOrder(assignmentRepository, taskRepository, membershipAccess);

      order.verify(assignmentRepository).findTaskIdByTenantIdAndAssignmentId(1L, 100L);

      order.verify(taskRepository).findForUpdate(1L, 10L);

      order.verify(assignmentRepository).findForUpdate(1L, 100L);

      order.verify(membershipAccess).requireBranch(2L, 1L, 101L, BranchAction.VIEW_TASK);

      verify(assignmentRepository, never()).saveAndFlush(any());

      assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
    } finally {
      TransactionSynchronizationManager.setActualTransactionActive(false);
    }
  }

  @Test
  void mutationAccessRejectsUnauthorizedStaff() {
    TransactionSynchronizationManager.setActualTransactionActive(true);

    try {
      assertThatThrownBy(() -> service.requireForMutation(otherStaff(), 100L))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

      verify(assignmentRepository, never()).saveAndFlush(any());
    } finally {
      TransactionSynchronizationManager.setActualTransactionActive(false);
    }
  }

  @Test
  void mutationAccessPreservesTenantIsolation() {
    TransactionSynchronizationManager.setActualTransactionActive(true);

    try {
      var foreignActor =
          new AssignmentActor(1L, 2L, 1L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

      when(assignmentRepository.findTaskIdByTenantIdAndAssignmentId(2L, 100L))
          .thenReturn(Optional.empty());

      assertThatThrownBy(() -> service.requireForMutation(foreignActor, 100L))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_NOT_FOUND));

      verify(taskRepository, never()).findForUpdate(any(), any());
      verify(assignmentRepository, never()).findForUpdate(any(), any());
      verify(assignmentRepository, never()).saveAndFlush(any());
    } finally {
      TransactionSynchronizationManager.setActualTransactionActive(false);
    }
  }
}
