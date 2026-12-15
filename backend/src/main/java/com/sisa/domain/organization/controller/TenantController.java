package com.sisa.domain.organization.controller;

import com.sisa.domain.organization.dto.response.MyTenantsResponse;
import com.sisa.domain.organization.service.MembershipQueryService;
import com.sisa.global.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tenants")
@RequiredArgsConstructor
public class TenantController {
  private final MembershipQueryService membershipQueryService;

  @GetMapping("/me")
  public ResponseEntity<MyTenantsResponse> listMine(
      @AuthenticationPrincipal AuthenticatedUser principal) {
    MyTenantsResponse response = membershipQueryService.findMyTenants(principal.userId());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
