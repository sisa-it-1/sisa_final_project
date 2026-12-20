package com.sisa.domain.task.service;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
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

    Long taskId =
        taskAssignmentRepository
            .findTaskIdByTenantIdAndAssignmentId(actor.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    Task task =
        taskRepository
            .findForUpdate(actor.tenantId(), taskId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    TaskAssignment assignment =
        taskAssignmentRepository
            .findForUpdate(actor.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    if (!Objects.equals(assignment.getTaskId(), taskId)) {
      throw new BusinessException(TaskErrorCode.TASK_NOT_FOUND);
    }

    if (!actor.managesBranch(assignment.getBranchId())) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.ASSIGN_TASK);

    if (task.getStatus() != TaskStatus.PUBLISHED
        || assignment.getStatus() != TaskAssignmentStatus.ASSIGNED) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_STATUS);
    }

    if (!Objects.equals(assignment.getVersion(), request.getVersion())) {
      throw new BusinessException(TaskErrorCode.TASK_VERSION_CONFLICT);
    }

    Long targetMembershipId = request.getAssigneeMembershipId();
    Long previousMembershipId = assignment.getTenantMembershipId();

    TenantMembership targetMembership = null;

    if (targetMembershipId != null) {
      targetMembership = validateAssignee(actor, assignment, targetMembershipId);
    }

    assignment.changeAssignee(targetMembershipId);

    TaskAssignment saved = taskAssignmentRepository.saveAndFlush(assignment);

    if (targetMembership != null && !Objects.equals(previousMembershipId, targetMembershipId)) {
      notificationCreationService.notifyTaskAssigned(
          saved.getTenantId(), targetMembership.getUserId(), saved.getId(), saved.getVersion());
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

    // 빈 IN 파라미터를 방지하기 위한 기본값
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

    // 현재 사용자의 테넌트 범위에서만 배정을 조회한다.
    // 다른 테넌트의 배정 ID는 조회되지 않는다.
    TaskAssignment assignment =
        taskAssignmentRepository
            .findByTenantIdAndId(actor.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    // 테넌트 내부에서 지점별 역할 권한을 확인한다.
    validateAssignmentAccess(actor, assignment);
    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), assignment.getBranchId(), BranchAction.VIEW_TASK);

    // 상위 업무 조회
    Task task =
        taskRepository
            .findByTenantIdAndId(actor.tenantId(), assignment.getTaskId())
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    LocalDateTime now = LocalDateTime.now();

    // 승인 또는 취소되지 않은 배정의 마감일 초과 여부
    boolean overdue =
        task.getDueAt() != null
            && task.getDueAt().isBefore(now)
            && assignment.getStatus() != TaskAssignmentStatus.APPROVED
            && assignment.getStatus() != TaskAssignmentStatus.CANCELLED;

    // 실제 제출 가능한 사용자와 상태인지 확인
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
        assignment.getVersion(),
        task.getVersion());
  }

  /** 배정 상세 조회 권한 검증 */
  private void validateAssignmentAccess(AssignmentActor actor, TaskAssignment assignment) {

    // 본사 관리자는 같은 테넌트의 모든 배정을 조회할 수 있다.
    if (actor.isHqAdmin()) {
      return;
    }

    Long branchId = assignment.getBranchId();

    // MANAGER 역할이 있는 지점은 해당 지점 전체 업무에 접근 가능
    if (actor.managedBranchIds().contains(branchId)) {
      return;
    }

    // STAFF 역할이 있는 지점은 본인 담당 또는 지점 공통 배정만 조회 가능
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

    // 해당 지점에서 STAFF 역할을 가진 사용자만 제출 가능
    if (!actor.isStaff(assignment.getBranchId())) {
      return false;
    }

    // 본인 담당 또는 지점 공통 배정이어야 한다.
    boolean assignedToMe =
        Objects.equals(assignment.getTenantMembershipId(), actor.tenantMembershipId());

    boolean branchWide = assignment.getTenantMembershipId() == null;

    if (!assignedToMe && !branchWide) {
      return false;
    }

    // 제출 가능한 배정 상태인지 확인한다.
    boolean validAssignmentStatus =
        assignment.getStatus() == TaskAssignmentStatus.ASSIGNED
            || assignment.getStatus() == TaskAssignmentStatus.REJECTED;

    if (!validAssignmentStatus) {
      return false;
    }

    // 상위 업무가 발행된 상태여야 한다.
    return task.getStatus() == TaskStatus.PUBLISHED;
  }

  /** 담당자 유효성 검증 */
  private TenantMembership validateAssignee(
      AssignmentActor actor, TaskAssignment assignment, Long targetMembershipId) {

    TenantMembership targetMembership =
        tenantMembershipRepository
            .findByTenantIdAndId(actor.tenantId(), targetMembershipId)
            .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));

    branchMembershipRepository
        .findByTenantIdAndBranchIdAndTenantMembershipId(
            actor.tenantId(), assignment.getBranchId(), targetMembershipId)
        .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));

    return targetMembership;
  }
}
