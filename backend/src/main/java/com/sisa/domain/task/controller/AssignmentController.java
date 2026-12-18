package com.sisa.domain.task.controller;

import com.sisa.domain.task.dto.AssigneeUpdateRequest;
import com.sisa.domain.task.dto.AssigneeUpdateResponse;
import com.sisa.domain.task.dto.AssignmentDetailResponse;
import com.sisa.domain.task.dto.AssignmentListResponse;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.domain.task.service.AssignmentService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tenants/{tenantId}/assignments")
@RequiredArgsConstructor
public class AssignmentController {

  private final AssignmentActorResolver assignmentActorResolver;
  private final AssignmentService assignmentService;

  @GetMapping
  public ResponseEntity<AssignmentListResponse> getList(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @RequestParam(required = false) Long branchId,
      @RequestParam(required = false) TaskAssignmentStatus status,
      @RequestParam(required = false) Long taskId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {

    AssignmentActor actor = assignmentActorResolver.resolve(principal, tenantId);

    AssignmentListResponse response =
        assignmentService.getList(actor, branchId, status, taskId, page, size);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  @GetMapping("/{assignmentId}")
  public ResponseEntity<AssignmentDetailResponse> getDetail(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @PathVariable Long assignmentId) {

    AssignmentActor actor = assignmentActorResolver.resolve(principal, tenantId);

    AssignmentDetailResponse response = assignmentService.getDetail(actor, assignmentId);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  @PatchMapping("/{assignmentId}/assignee")
  public ResponseEntity<AssigneeUpdateResponse> changeAssignee(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable Long tenantId,
      @PathVariable Long assignmentId,
      @Valid @RequestBody AssigneeUpdateRequest request) {

    AssignmentActor actor = assignmentActorResolver.resolve(principal, tenantId);

    AssigneeUpdateResponse response =
        assignmentService.changeAssignee(actor, assignmentId, request);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
