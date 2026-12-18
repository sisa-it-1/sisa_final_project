package com.sisa.domain.organization.controller;

import com.sisa.domain.organization.dto.request.BranchMembershipPutRequest;
import com.sisa.domain.organization.dto.request.TenantMembershipUpdateRequest;
import com.sisa.domain.organization.service.MembershipService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/memberships")
@RequiredArgsConstructor
public class MembershipChangeController {
  private final MembershipService membershipService;

  @PatchMapping("/{membershipId}")
  public ResponseEntity<Void> updateTenant(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable @Positive Long membershipId,
      @Valid @RequestBody TenantMembershipUpdateRequest request) {
    membershipService.updateTenantMembership(
        principal.userId(),
        principal.requireTenantId(),
        membershipId,
        request.role(),
        request.status());
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @PutMapping("/{membershipId}/branches/{branchId}")
  public ResponseEntity<Void> putBranch(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @PathVariable @Positive Long membershipId,
      @PathVariable @Positive Long branchId,
      @Valid @RequestBody BranchMembershipPutRequest request) {
    membershipService.putBranchMembership(
        principal.userId(),
        principal.requireTenantId(),
        membershipId,
        branchId,
        request.role(),
        request.status());
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }
}
