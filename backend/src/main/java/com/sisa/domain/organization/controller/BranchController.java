package com.sisa.domain.organization.controller;

import com.sisa.domain.organization.dto.request.BranchCreateRequest;
import com.sisa.domain.organization.dto.request.BranchUpdateRequest;
import com.sisa.domain.organization.dto.response.BranchResponse;
import com.sisa.domain.organization.dto.response.OrganizationPageResponse;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.service.BranchService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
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
@RequestMapping("/api/branches")
@RequiredArgsConstructor
public class BranchController {
  private final BranchService branchService;

  @PostMapping
  public ResponseEntity<BranchResponse> create(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @Valid @RequestBody BranchCreateRequest request) {
    BranchResponse result =
        branchService.create(
            principal.userId(), principal.requireTenantId(), request.name(), request.address());
    return ResponseEntity.status(HttpStatus.CREATED)
        .cacheControl(CacheControl.noStore())
        .body(result);
  }

  @GetMapping
  public ResponseEntity<OrganizationPageResponse<BranchResponse>> list(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @RequestParam(defaultValue = "ACTIVE") OrganizationStatus status,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
    var result =
        branchService.list(principal.userId(), principal.requireTenantId(), status, page, size);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(OrganizationPageResponse.from(result));
  }

  @GetMapping("/{branchId}")
  public ResponseEntity<BranchResponse> get(
      @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable @Positive Long branchId) {
    BranchResponse result =
        branchService.get(principal.userId(), principal.requireTenantId(), branchId);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
  }

  @PatchMapping("/{branchId}")
  public ResponseEntity<BranchResponse> update(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable @Positive Long branchId,
      @Valid @RequestBody BranchUpdateRequest request) {
    BranchResponse result =
        branchService.update(
            principal.userId(),
            principal.requireTenantId(),
            branchId,
            request.getName(),
            request.isAddressProvided(),
            request.getAddress());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
  }
}
