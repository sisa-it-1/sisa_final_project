package com.sisa.domain.task.service;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.task.dto.TaskCreateRequest;
import com.sisa.domain.task.dto.TaskResponse;
import com.sisa.domain.task.dto.TaskSummary;
import com.sisa.domain.task.dto.TaskUpdateRequest;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class TaskService {

  private final TaskRepository taskRepository;
  private final TenantRepository tenantRepository;

  public TaskResponse create(TaskActor actor, TaskCreateRequest request) {
    validateHqAdmin(actor);
    validateActiveTenant(actor.tenantId());

    validateTitle(request.title());
    validateContent(request.content());
    validateDueAt(request.dueAt());

    Task task =
        Task.create(
            actor.tenantId(), actor.userId(), request.title(), request.content(), request.dueAt());

    return TaskResponse.from(taskRepository.save(task));
  }

  public TaskResponse updateDraft(TaskActor actor, Long taskId, TaskUpdateRequest request) {

    validateHqAdmin(actor);
    validateActiveTenant(actor.tenantId());

    Task task =
        taskRepository
            .findForUpdate(actor.tenantId(), taskId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    if (!Objects.equals(task.getVersion(), request.version())) {
      throw new BusinessException(TaskErrorCode.TASK_VERSION_CONFLICT);
    }

    if (task.getStatus() != TaskStatus.DRAFT) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_STATUS);
    }

    String title = request.title() != null ? request.title() : task.getTitle();
    String content = request.content() != null ? request.content() : task.getContent();
    LocalDateTime dueAt = request.dueAt() != null ? request.dueAt() : task.getDueAt();

    validateTitle(title);
    validateContent(content);
    validateDueAt(dueAt);

    task.update(title, content, dueAt);

    return TaskResponse.from(task);
  }

  @Transactional(readOnly = true)
  public TaskResponse getDetail(TaskActor actor, Long taskId) {
    validateHqAdmin(actor);
    validateActiveTenant(actor.tenantId());

    Task task =
        taskRepository
            .findByTenantIdAndId(actor.tenantId(), taskId)
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_NOT_FOUND));

    return TaskResponse.from(task);
  }

  @Transactional(readOnly = true)
  public Page<TaskSummary> getList(TaskActor actor, TaskStatus status, Pageable pageable) {

    validateHqAdmin(actor);
    validateActiveTenant(actor.tenantId());

    Page<Task> tasks =
        status == null
            ? taskRepository.findAllByTenantIdOrderByCreatedAtDescIdDesc(actor.tenantId(), pageable)
            : taskRepository.findAllByTenantIdAndStatusOrderByCreatedAtDescIdDesc(
                actor.tenantId(), status, pageable);

    return tasks.map(TaskSummary::from);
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

  private void validateTitle(String title) {
    if (title == null
        || title.isBlank()
        || title.strip().codePointCount(0, title.strip().length()) > 200) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_TITLE);
    }
  }

  private void validateContent(String content) {
    if (content != null && content.length() > 10000) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_CONTENT);
    }
  }

  private void validateDueAt(LocalDateTime dueAt) {
    if (dueAt == null || !dueAt.isAfter(LocalDateTime.now())) {
      throw new BusinessException(TaskErrorCode.TASK_INVALID_DUE_AT);
    }
  }
}
