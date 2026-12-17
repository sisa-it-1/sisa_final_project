package com.sisa.domain.task.service;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.task.dto.TaskCancelResponse;
import com.sisa.domain.task.dto.TaskPublishRequest;
import com.sisa.domain.task.dto.TaskPublishResponse;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TaskPublishService {

  private final TaskRepository taskRepository;
  private final TaskAssignmentRepository taskAssignmentRepository;
  private final BranchRepository branchRepository;
  private final TenantRepository tenantRepository;

  /** T05: 업무 발행 및 지점별 배정 생성 */
  @Transactional
  public TaskPublishResponse publish(TaskActor actor, Long taskId, TaskPublishRequest request) {

    validateHqAdmin(actor);
    validateActiveTenant(actor.tenantId());

    if (request == null || request.branchIds() == null || request.branchIds().isEmpty()) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    if (request.version() == null || request.version() < 0) {
      throw new BusinessException(TaskErrorCode.TASK_VERSION_CONFLICT);
    }

    Task task =
        taskRepository
            .findForUpdate(actor.tenantId(), taskId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    if (!Objects.equals(task.getVersion(), request.version())) {
      throw new BusinessException(TaskErrorCode.TASK_VERSION_CONFLICT);
    }

    if (task.getStatus() != com.sisa.domain.task.entity.TaskStatus.DRAFT) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_STATUS);
    }

    List<Long> branchIds = request.branchIds();

    // 중복 지점 ID 검증
    Set<Long> uniqueBranchIds = new HashSet<>(branchIds);

    if (uniqueBranchIds.size() != branchIds.size()) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    // 모든 지점이 같은 테넌트의 활성 지점인지 먼저 검증
    for (Long branchId : branchIds) {
      if (branchId == null || branchId <= 0) {
        throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
      }

      branchRepository
          .findByTenantIdAndIdAndStatus(actor.tenantId(), branchId, OrganizationStatus.ACTIVE)
          .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));
    }

    LocalDateTime now = LocalDateTime.now();

    // 업무 발행
    task.publish(now);

    Task publishedTask = taskRepository.saveAndFlush(task);

    // 지점별 배정 생성
    List<TaskAssignment> assignments = new ArrayList<>();

    for (Long branchId : branchIds) {
      assignments.add(
          TaskAssignment.create(
              actor.tenantId(), publishedTask.getId(), branchId, null, actor.userId(), now));
    }

    List<TaskAssignment> savedAssignments = taskAssignmentRepository.saveAllAndFlush(assignments);

    return TaskPublishResponse.from(publishedTask, savedAssignments);
  }

  /** T05: 업무 취소 */
  @Transactional
  public TaskCancelResponse cancel(TaskActor actor, Long taskId, Long version) {

    validateHqAdmin(actor);
    validateActiveTenant(actor.tenantId());

    if (version == null || version < 0) {
      throw new BusinessException(TaskErrorCode.TASK_VERSION_CONFLICT);
    }

    Task task =
        taskRepository
            .findForUpdate(actor.tenantId(), taskId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    if (!Objects.equals(task.getVersion(), version)) {
      throw new BusinessException(TaskErrorCode.TASK_VERSION_CONFLICT);
    }

    // 현재 정책: DRAFT 업무만 취소 가능
    // PUBLISHED 업무는 보고서 이력 검증 기능이 준비될 때까지 취소 불가
    if (task.getStatus() != com.sisa.domain.task.entity.TaskStatus.DRAFT) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_STATUS);
    }

    task.cancel(LocalDateTime.now());

    Task cancelledTask = taskRepository.saveAndFlush(task);

    return TaskCancelResponse.from(cancelledTask);
  }

  private void validateHqAdmin(TaskActor actor) {
    if (actor == null || actor.role() != TaskRole.HQ_ADMIN) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }
  }

  private void validateActiveTenant(Long tenantId) {
    boolean active =
        tenantRepository.findByIdAndStatus(tenantId, OrganizationStatus.ACTIVE).isPresent();

    if (!active) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }
  }
}
