package com.sisa.domain.task.controller;

import com.sisa.domain.task.dto.AssignmentTranslationResponse;
import com.sisa.domain.task.dto.TaskTranslationRequest;
import com.sisa.domain.task.dto.TaskTranslationResponse;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.domain.task.service.TaskActor;
import com.sisa.domain.task.service.TaskActorResolver;
import com.sisa.domain.task.service.TaskTranslationService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 업무 지시(제목·본문) 번역 API를 제공하는 Controller. 번역문은 저장하지 않는다.
 *
 * <p>각 API는 대응하는 상세 조회 API와 같은 Actor Resolver와 상세 조회 Service를 사용하므로 권한이 넓어지지 않는다.
 */
@RestController
@RequestMapping("/api/tenants/{tenantId}")
@RequiredArgsConstructor
public class TaskTranslationController {

  private final TaskActorResolver taskActorResolver;
  private final AssignmentActorResolver assignmentActorResolver;
  private final TaskTranslationService taskTranslationService;

  /** TRN-API-04: 본사 관리자의 업무 상세에서 업무 지시를 번역한다. */
  @PostMapping("/tasks/{taskId}/translations")
  public ResponseEntity<TaskTranslationResponse> translateTask(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @PathVariable Long taskId,
      @Valid @RequestBody TaskTranslationRequest request) {

    TaskActor actor = taskActorResolver.resolve(principal, tenantId);
    TaskTranslationResponse response =
        taskTranslationService.translateTask(actor, taskId, request.targetLanguage());

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  /** TRN-API-05: 배정 업무 상세에서 업무 지시를 번역한다. */
  @PostMapping("/assignments/{assignmentId}/translations")
  public ResponseEntity<AssignmentTranslationResponse> translateAssignment(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @PathVariable Long assignmentId,
      @Valid @RequestBody TaskTranslationRequest request) {

    AssignmentActor actor = assignmentActorResolver.resolve(principal, tenantId);
    AssignmentTranslationResponse response =
        taskTranslationService.translateAssignment(actor, assignmentId, request.targetLanguage());

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
