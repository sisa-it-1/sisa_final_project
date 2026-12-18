package com.sisa.domain.task.service;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.task.api.AssignmentAccess;
import com.sisa.domain.task.api.AssignmentTransitions;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.error.BusinessException;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class AssignmentTransitionService implements AssignmentTransitions, AssignmentAccess {

  private final TaskAssignmentRepository taskAssignmentRepository;
  private final TaskRepository taskRepository;
  private final MembershipAccess membershipAccess;

  @Override
  @Transactional(readOnly = true)
  public AssignmentView requireAccessible(AssignmentActor actor, Long assignmentId) {

    if (actor == null || assignmentId == null || assignmentId <= 0) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    TaskAssignment assignment =
        taskAssignmentRepository
            .findByTenantIdAndId(actor.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    validateViewAccess(actor, assignment);

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.VIEW_TASK);

    Task task =
        taskRepository
            .findByTenantIdAndId(actor.tenantId(), assignment.getTaskId())
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    boolean canSubmit = canSubmit(actor, assignment, task);
    boolean canReview = canReview(actor, assignment, task);

    return new AssignmentView(
        assignment.getId(),
        assignment.getTenantId(),
        assignment.getBranchId(),
        assignment.getTenantMembershipId(),
        assignment.getStatus(),
        assignment.getVersion(),
        canSubmit,
        canReview);
  }

  @Override
  public void transition(
      AssignmentActor actor,
      Long assignmentId,
      TaskAssignmentStatus expected,
      TaskAssignmentStatus next,
      Long expectedVersion) {

    if (actor == null
        || assignmentId == null
        || assignmentId <= 0
        || expected == null
        || next == null
        || expectedVersion == null) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    TaskAssignment assignment =
        taskAssignmentRepository
            .findForUpdate(actor.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    validateViewAccess(actor, assignment);

    if (isSubmission(expected, next)) {
      validateSubmitter(actor, assignment);
      membershipAccess.requireBranch(
          actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.EXECUTE_TASK);
    } else if (isReview(expected, next)) {
      validateReviewer(actor, assignment);
      membershipAccess.requireBranch(
          actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.REVIEW_TASK);
    } else {
      membershipAccess.requireBranch(
          actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.VIEW_TASK);
      throw new BusinessException(TaskErrorCode.TASK_INVALID_STATUS);
    }

    if (!Objects.equals(assignment.getVersion(), expectedVersion)) {
      throw new BusinessException(TaskErrorCode.TASK_VERSION_CONFLICT);
    }

    if (assignment.getStatus() != expected) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_STATUS);
    }

    Task task =
        taskRepository
            .findByTenantIdAndId(actor.tenantId(), assignment.getTaskId())
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    if (task.getStatus() != TaskStatus.PUBLISHED) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_STATUS);
    }

    assignment.changeStatus(next);
    taskAssignmentRepository.saveAndFlush(assignment);
  }

  private void validateViewAccess(AssignmentActor actor, TaskAssignment assignment) {

    if (actor.isHqAdmin() || actor.managedBranchIds().contains(assignment.getBranchId())) {
      return;
    }

    if (actor.isStaff(assignment.getBranchId())) {
      boolean assignedToMe =
          Objects.equals(assignment.getTenantMembershipId(), actor.tenantMembershipId());

      boolean branchWide = assignment.getTenantMembershipId() == null;

      if (assignedToMe || branchWide) {
        return;
      }
    }

    throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
  }

  private boolean canSubmit(AssignmentActor actor, TaskAssignment assignment, Task task) {

    if (!actor.isStaff(assignment.getBranchId())) {
      return false;
    }

    boolean assignedToMe =
        Objects.equals(assignment.getTenantMembershipId(), actor.tenantMembershipId());

    boolean branchWide = assignment.getTenantMembershipId() == null;

    boolean validStatus =
        assignment.getStatus() == TaskAssignmentStatus.ASSIGNED
            || assignment.getStatus() == TaskAssignmentStatus.REJECTED;

    return (assignedToMe || branchWide) && validStatus && task.getStatus() == TaskStatus.PUBLISHED;
  }

  private boolean canReview(AssignmentActor actor, TaskAssignment assignment, Task task) {

    if (task.getStatus() != TaskStatus.PUBLISHED
        || assignment.getStatus() != TaskAssignmentStatus.IN_REVIEW) {
      return false;
    }

    if (!actor.isHqAdmin() && !actor.managesBranch(assignment.getBranchId())) {
      return false;
    }

    return membershipAccess.canAccessBranch(
        actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.REVIEW_TASK);
  }

  private void validateSubmitter(AssignmentActor actor, TaskAssignment assignment) {

    if (!actor.isStaff(assignment.getBranchId())) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    boolean assignedToMe =
        Objects.equals(assignment.getTenantMembershipId(), actor.tenantMembershipId());

    boolean branchWide = assignment.getTenantMembershipId() == null;

    if (!assignedToMe && !branchWide) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }
  }

  private void validateReviewer(AssignmentActor actor, TaskAssignment assignment) {

    if (!actor.isHqAdmin() && !actor.managesBranch(assignment.getBranchId())) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }
  }

  private boolean isSubmission(TaskAssignmentStatus expected, TaskAssignmentStatus next) {

    return (expected == TaskAssignmentStatus.ASSIGNED && next == TaskAssignmentStatus.IN_REVIEW)
        || (expected == TaskAssignmentStatus.REJECTED && next == TaskAssignmentStatus.IN_REVIEW);
  }

  private boolean isReview(TaskAssignmentStatus expected, TaskAssignmentStatus next) {

    return expected == TaskAssignmentStatus.IN_REVIEW
        && (next == TaskAssignmentStatus.APPROVED || next == TaskAssignmentStatus.REJECTED);
  }
}
