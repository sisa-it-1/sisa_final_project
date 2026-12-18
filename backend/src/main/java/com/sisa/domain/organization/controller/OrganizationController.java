package com.sisa.domain.organization.controller;

import com.sisa.domain.organization.dto.TenantMembershipResponse;
import com.sisa.domain.organization.service.TenantMembershipService;
import com.sisa.global.security.AuthenticatedUser;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/organizations")
@RequiredArgsConstructor
public class OrganizationController {

  private final TenantMembershipService tenantMembershipService;

  @GetMapping("/me/memberships")
  public ResponseEntity<List<TenantMembershipResponse>> getMyMemberships(
      @AuthenticationPrincipal AuthenticatedUser principal) {

    List<TenantMembershipResponse> response = tenantMembershipService.getMyMemberships(principal);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
