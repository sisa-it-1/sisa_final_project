package com.sisa.domain.task.controller;

import com.sisa.domain.task.dto.TaskCancelRequest;
import com.sisa.domain.task.dto.TaskCancelResponse;
import com.sisa.domain.task.dto.TaskCreateRequest;
import com.sisa.domain.task.dto.TaskPublishRequest;
import com.sisa.domain.task.dto.TaskPublishResponse;
import com.sisa.domain.task.dto.TaskResponse;
import com.sisa.domain.task.dto.TaskSummary;
import com.sisa.domain.task.dto.TaskUpdateRequest;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.service.TaskActor;
import com.sisa.domain.task.service.TaskActorResolver;
import com.sisa.domain.task.service.TaskPublishService;
import com.sisa.domain.task.service.TaskService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tenants/{tenantId}/tasks")
@RequiredArgsConstructor
public class TaskController {

  private final TaskService taskService;
  private final TaskActorResolver taskActorResolver;
  private final TaskPublishService taskPublishService;

  @PostMapping
  public ResponseEntity<TaskResponse> create(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @Valid @RequestBody TaskCreateRequest request) {

    TaskActor actor = taskActorResolver.resolve(principal, tenantId);
    TaskResponse response = taskService.create(actor, request);

    return ResponseEntity.status(HttpStatus.CREATED)
        .cacheControl(CacheControl.noStore())
        .body(response);
  }

  @GetMapping
  public ResponseEntity<Page<TaskSummary>> getList(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @RequestParam(required = false) TaskStatus status,
      Pageable pageable) {

    TaskActor actor = taskActorResolver.resolve(principal, tenantId);
    Page<TaskSummary> response = taskService.getList(actor, status, pageable);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  @GetMapping("/{taskId}")
  public ResponseEntity<TaskResponse> getDetail(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @PathVariable Long taskId) {

    TaskActor actor = taskActorResolver.resolve(principal, tenantId);
    TaskResponse response = taskService.getDetail(actor, taskId);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  @PatchMapping("/{taskId}")
  public ResponseEntity<TaskResponse> updateDraft(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @PathVariable Long taskId,
      @Valid @RequestBody TaskUpdateRequest request) {

    TaskActor actor = taskActorResolver.resolve(principal, tenantId);
    TaskResponse response = taskService.updateDraft(actor, taskId, request);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  @PostMapping("/{taskId}/publish")
  public ResponseEntity<TaskPublishResponse> publish(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @PathVariable Long taskId,
      @Valid @RequestBody TaskPublishRequest request) {

    TaskActor actor = taskActorResolver.resolve(principal, tenantId);

    TaskPublishResponse response = taskPublishService.publish(actor, taskId, request);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  @PostMapping("/{taskId}/cancel")
  public ResponseEntity<TaskCancelResponse> cancel(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @PathVariable Long taskId,
      @Valid @RequestBody TaskCancelRequest request) {

    TaskActor actor = taskActorResolver.resolve(principal, tenantId);

    TaskCancelResponse response = taskPublishService.cancel(actor, taskId, request.version());

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
