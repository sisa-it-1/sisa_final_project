package com.sisa.domain.report.service;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.domain.task.service.AssignmentTransitionService;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReportAssignmentAccessAdapter implements ReportSubmissionAccess, ReportReviewAccess {

  private final TaskRepository taskRepository;
  private final TaskAssignmentRepository assignmentRepository;
  private final AssignmentActorResolver actorResolver;
  private final AssignmentTransitionService transitionService;
  private final MembershipAccess membershipAccess;

  @Override
  public SubmissionContext lockForSubmission(Long assignmentId) {
    AuthenticatedUser principal = currentUser();
    AssignmentActor actor = actorResolver.resolve(principal, principal.requireTenantId());

    TaskAssignment assignment = lockTaskThenAssignment(actor.tenantId(), assignmentId);

    Task task =
        taskRepository
            .findByTenantIdAndId(actor.tenantId(), assignment.getTaskId())
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    if (task.getStatus() != TaskStatus.PUBLISHED || !actor.isStaff(assignment.getBranchId())) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    boolean assignedToMe =
        Objects.equals(assignment.getTenantMembershipId(), actor.tenantMembershipId());
    boolean branchWide = assignment.getTenantMembershipId() == null;

    if (!assignedToMe && !branchWide) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.EXECUTE_TASK);

    SubmissionState state =
        switch (assignment.getStatus()) {
          case ASSIGNED -> SubmissionState.ASSIGNED;
          case REJECTED -> SubmissionState.REJECTED;
          default -> throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
        };

    return new SubmissionContext(
        actor.tenantId(), actor.userId(), assignment.getId(), assignment.getVersion(), state);
  }

  @Override
  public void markInReview(SubmissionContext context) {
    AuthenticatedUser principal = currentUser();
    validateSubmissionContext(context, principal);

    AssignmentActor actor = actorResolver.resolve(principal, context.tenantId());
    TaskAssignment assignment = lockTaskThenAssignment(context.tenantId(), context.assignmentId());

    if (!Objects.equals(assignment.getVersion(), context.version())) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    TaskAssignmentStatus expected =
        switch (context.state()) {
          case ASSIGNED -> TaskAssignmentStatus.ASSIGNED;
          case REJECTED -> TaskAssignmentStatus.REJECTED;
        };

    transitionService.transition(
        actor, assignment.getId(), expected, TaskAssignmentStatus.IN_REVIEW, context.version());
  }

  @Override
  public ReviewContext requireReviewer() {
    AuthenticatedUser principal = currentUser();
    Long tenantId = principal.requireTenantId();

    actorResolver.resolve(principal, tenantId);

    return new ReviewContext(tenantId, principal.userId());
  }

  @Override
  public AssignmentReviewState lockForReview(ReviewContext context, Long assignmentId) {
    return lockReview(context, assignmentId).state();
  }

  @Override
  public void markApproved(ReviewContext context, Long assignmentId) {
    changeReviewStatus(context, assignmentId, TaskAssignmentStatus.APPROVED);
  }

  @Override
  public void markRejected(ReviewContext context, Long assignmentId) {
    changeReviewStatus(context, assignmentId, TaskAssignmentStatus.REJECTED);
  }

  private void changeReviewStatus(
      ReviewContext context, Long assignmentId, TaskAssignmentStatus next) {

    ReviewLock lock = lockReview(context, assignmentId);

    if (lock.state() != AssignmentReviewState.IN_REVIEW) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    transitionService.transition(
        lock.actor(),
        assignmentId,
        TaskAssignmentStatus.IN_REVIEW,
        next,
        lock.assignment().getVersion());
  }

  private ReviewLock lockReview(ReviewContext context, Long assignmentId) {
    AuthenticatedUser principal = currentUser();

    if (context == null
        || !Objects.equals(context.tenantId(), principal.requireTenantId())
        || !Objects.equals(context.userId(), principal.userId())) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    AssignmentActor actor = actorResolver.resolve(principal, context.tenantId());
    TaskAssignment assignment = lockTaskThenAssignment(context.tenantId(), assignmentId);

    Task task =
        taskRepository
            .findByTenantIdAndId(context.tenantId(), assignment.getTaskId())
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    if (task.getStatus() != TaskStatus.PUBLISHED
        || (!actor.isHqAdmin() && !actor.managesBranch(assignment.getBranchId()))) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.REVIEW_TASK);

    AssignmentReviewState state =
        switch (assignment.getStatus()) {
          case ASSIGNED -> AssignmentReviewState.ASSIGNED;
          case IN_REVIEW -> AssignmentReviewState.IN_REVIEW;
          case APPROVED -> AssignmentReviewState.APPROVED;
          case REJECTED -> AssignmentReviewState.REJECTED;
          case CANCELLED -> AssignmentReviewState.CANCELLED;
        };

    return new ReviewLock(actor, assignment, state);
  }

  private TaskAssignment lockTaskThenAssignment(Long tenantId, Long assignmentId) {
    if (assignmentId == null || assignmentId <= 0) {
      throw new BusinessException(ReportErrorCode.NOT_FOUND);
    }

    TaskAssignment initial =
        assignmentRepository
            .findByTenantIdAndId(tenantId, assignmentId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    taskRepository
        .findForUpdate(tenantId, initial.getTaskId())
        .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    return assignmentRepository
        .findForUpdate(tenantId, assignmentId)
        .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));
  }

  private AuthenticatedUser currentUser() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

    if (authentication == null
        || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    return principal;
  }

  private void validateSubmissionContext(SubmissionContext context, AuthenticatedUser principal) {
    if (context == null
        || !Objects.equals(context.tenantId(), principal.requireTenantId())
        || !Objects.equals(context.userId(), principal.userId())) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }
  }

  private record ReviewLock(
      AssignmentActor actor, TaskAssignment assignment, AssignmentReviewState state) {}
}
