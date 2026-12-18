package com.sisa.domain.task.service;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.task.dto.AssigneeUpdateRequest;
import com.sisa.domain.task.dto.AssigneeUpdateResponse;
import com.sisa.domain.task.dto.AssignmentDetailResponse;
import com.sisa.domain.task.dto.AssignmentListResponse;
import com.sisa.domain.task.dto.AssignmentSummaryResponse;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AssignmentService {

  private final TaskAssignmentRepository taskAssignmentRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final BranchMembershipRepository branchMembershipRepository;
  private final TaskRepository taskRepository;
  private final MembershipAccess membershipAccess;
  private final NotificationCreationService notificationCreationService;

  /** T06: 배정 담당자 변경 */
  @Transactional
  public AssigneeUpdateResponse changeAssignee(
      AssignmentActor actor, Long assignmentId, AssigneeUpdateRequest request) {

    if (actor == null || request == null) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    if (!request.isAssigneeMembershipIdProvided()) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    TaskAssignment assignment =
        taskAssignmentRepository
            .findForUpdate(actor.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    if (!actor.managesBranch(assignment.getBranchId())) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.ASSIGN_TASK);

    Task task =
        taskRepository
            .findByTenantIdAndId(actor.tenantId(), assignment.getTaskId())
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    if (task.getStatus() != TaskStatus.PUBLISHED
        || assignment.getStatus() != TaskAssignmentStatus.ASSIGNED) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_STATUS);
    }

    if (!Objects.equals(assignment.getVersion(), request.getVersion())) {
      throw new BusinessException(TaskErrorCode.TASK_VERSION_CONFLICT);
    }

    Long previousMembershipId = assignment.getTenantMembershipId();
    Long targetMembershipId = request.getAssigneeMembershipId();

    if (targetMembershipId != null) {
      validateAssignee(actor, assignment, targetMembershipId);
    }

    assignment.changeAssignee(targetMembershipId);

    TaskAssignment saved = taskAssignmentRepository.saveAndFlush(assignment);

    if (targetMembershipId != null && !Objects.equals(previousMembershipId, targetMembershipId)) {

      Long recipientUserId =
          tenantMembershipRepository
              .findByTenantIdAndId(actor.tenantId(), targetMembershipId)
              .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
              .map(membership -> membership.getUserId())
              .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));

      notificationCreationService.notifyTaskAssigned(
          actor.tenantId(), recipientUserId, saved.getId(), request.getVersion());
    }

    return AssigneeUpdateResponse.from(saved);
  }

  /** T06: 배정 목록 조회 */
  @Transactional(readOnly = true)
  public AssignmentListResponse getList(
      AssignmentActor actor,
      Long branchId,
      TaskAssignmentStatus status,
      Long taskId,
      int page,
      int size) {

    if (actor == null) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    if ((branchId != null && branchId <= 0)
        || (taskId != null && taskId <= 0)
        || page < 0
        || size < 1
        || size > 100) {
      throw new IllegalArgumentException("Invalid assignment list filter.");
    }

    membershipAccess.requireTenant(actor.userId(), actor.tenantId());

    Set<Long> managedBranchIds =
        actor.managedBranchIds().isEmpty() ? Set.of(-1L) : actor.managedBranchIds();

    Set<Long> staffBranchIds =
        actor.staffBranchIds().isEmpty() ? Set.of(-1L) : actor.staffBranchIds();

    Page<AssignmentSummaryResponse> result =
        taskAssignmentRepository.findAssignmentSummaries(
            actor.tenantId(),
            actor.isHqAdmin(),
            actor.isBranchManager(),
            actor.isStaff(),
            managedBranchIds,
            staffBranchIds,
            actor.tenantMembershipId(),
            branchId,
            status,
            taskId,
            LocalDateTime.now(),
            PageRequest.of(page, size));

    return AssignmentListResponse.from(result);
  }

  /** T06: 배정 상세 조회 */
  @Transactional(readOnly = true)
  public AssignmentDetailResponse getDetail(AssignmentActor actor, Long assignmentId) {

    if (actor == null) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    if (assignmentId == null || assignmentId <= 0) {
      throw new BusinessException(TaskErrorCode.TASK_NOT_FOUND);
    }

    TaskAssignment assignment =
        taskAssignmentRepository
            .findByTenantIdAndId(actor.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    validateAssignmentAccess(actor, assignment);

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.VIEW_TASK);

    Task task =
        taskRepository
            .findByTenantIdAndId(actor.tenantId(), assignment.getTaskId())
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    LocalDateTime now = LocalDateTime.now();

    boolean overdue =
        task.getDueAt() != null
            && task.getDueAt().isBefore(now)
            && assignment.getStatus() != TaskAssignmentStatus.APPROVED
            && assignment.getStatus() != TaskAssignmentStatus.CANCELLED;

    boolean canSubmit = canSubmit(actor, assignment, task);

    return new AssignmentDetailResponse(
        assignment.getId(),
        assignment.getTaskId(),
        assignment.getBranchId(),
        assignment.getTenantMembershipId(),
        task.getTitle(),
        task.getContent(),
        task.getDueAt(),
        assignment.getStatus(),
        overdue,
        canSubmit,
        assignment.getVersion());
  }

  /** 배정 상세 조회 권한 검증 */
  private void validateAssignmentAccess(AssignmentActor actor, TaskAssignment assignment) {

    if (actor.isHqAdmin()) {
      return;
    }

    Long branchId = assignment.getBranchId();

    if (actor.managedBranchIds().contains(branchId)) {
      return;
    }

    if (actor.isStaff(branchId)) {
      boolean assignedToMe =
          Objects.equals(assignment.getTenantMembershipId(), actor.tenantMembershipId());

      boolean branchWide = assignment.getTenantMembershipId() == null;

      if (assignedToMe || branchWide) {
        return;
      }
    }

    throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
  }

  /** 실제 배정 제출 가능 여부 */
  private boolean canSubmit(AssignmentActor actor, TaskAssignment assignment, Task task) {

    if (!actor.isStaff(assignment.getBranchId())) {
      return false;
    }

    boolean assignedToMe =
        Objects.equals(assignment.getTenantMembershipId(), actor.tenantMembershipId());

    boolean branchWide = assignment.getTenantMembershipId() == null;

    if (!assignedToMe && !branchWide) {
      return false;
    }

    boolean validAssignmentStatus =
        assignment.getStatus() == TaskAssignmentStatus.ASSIGNED
            || assignment.getStatus() == TaskAssignmentStatus.REJECTED;

    if (!validAssignmentStatus) {
      return false;
    }

    return task.getStatus() == TaskStatus.PUBLISHED;
  }

  /** 담당자 유효성 검증 */
  private void validateAssignee(
      AssignmentActor actor, TaskAssignment assignment, Long targetMembershipId) {

    tenantMembershipRepository
        .findByTenantIdAndId(actor.tenantId(), targetMembershipId)
        .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));

    branchMembershipRepository
        .findByTenantIdAndBranchIdAndTenantMembershipId(
            actor.tenantId(), assignment.getBranchId(), targetMembershipId)
        .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));
  }
}
