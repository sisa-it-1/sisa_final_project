package com.sisa.domain.organization.controller;

import com.sisa.domain.organization.dto.response.MembershipResponse;
import com.sisa.domain.organization.dto.response.OrganizationPageResponse;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.service.MembershipQueryService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/memberships")
@RequiredArgsConstructor
public class MembershipController {
  private final MembershipQueryService membershipQueryService;

  @GetMapping
  public ResponseEntity<OrganizationPageResponse<MembershipResponse>> list(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @RequestParam(required = false) @Positive Long branchId,
      @RequestParam(defaultValue = "ACTIVE") MembershipStatus status,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
    var result =
        membershipQueryService.listResponses(
            principal.userId(), principal.requireTenantId(), branchId, status, page, size);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(OrganizationPageResponse.from(result));
  }
}
