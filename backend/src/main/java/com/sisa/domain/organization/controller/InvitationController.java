package com.sisa.domain.organization.controller;

import com.sisa.domain.organization.dto.request.InvitationAcceptRequest;
import com.sisa.domain.organization.dto.request.InvitationCreateRequest;
import com.sisa.domain.organization.dto.response.InvitationAcceptanceResponse;
import com.sisa.domain.organization.dto.response.InvitationResponse;
import com.sisa.domain.organization.dto.response.InvitationSummary;
import com.sisa.domain.organization.dto.response.OrganizationPageResponse;
import com.sisa.domain.organization.entity.InvitationStatus;
import com.sisa.domain.organization.service.InvitationService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/invitations")
@RequiredArgsConstructor
public class InvitationController {
  private final InvitationService invitationService;

  @PostMapping
  public ResponseEntity<InvitationResponse> create(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @Valid @RequestBody InvitationCreateRequest request) {
    InvitationResponse result =
        invitationService.issue(
            principal.userId(),
            principal.requireTenantId(),
            request.email(),
            request.tenantRole(),
            request.branchId(),
            request.branchRole());
    return ResponseEntity.status(HttpStatus.CREATED)
        .cacheControl(CacheControl.noStore())
        .body(result);
  }

  @PostMapping("/accept")
  public ResponseEntity<InvitationAcceptanceResponse> accept(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @Valid @RequestBody InvitationAcceptRequest request) {
    InvitationAcceptanceResponse result =
        invitationService.accept(principal.userId(), request.token());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
  }

  @GetMapping
  public ResponseEntity<OrganizationPageResponse<InvitationSummary>> list(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @RequestParam(required = false) @Positive Long branchId,
      @RequestParam(required = false) InvitationStatus status,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
    var result =
        invitationService.list(
            principal.userId(),
            principal.requireTenantId(),
            branchId,
            status,
            PageRequest.of(page, size));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(OrganizationPageResponse.from(result));
  }

  @PostMapping("/{invitationId}/revoke")
  public ResponseEntity<InvitationSummary> revoke(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable @Positive Long invitationId) {
    InvitationSummary result =
        invitationService.revoke(principal.userId(), principal.requireTenantId(), invitationId);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
  }
}
