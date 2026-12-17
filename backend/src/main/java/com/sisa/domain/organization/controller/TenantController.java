package com.sisa.domain.organization.controller;

import com.sisa.domain.organization.dto.request.TenantCreateRequest;
import com.sisa.domain.organization.dto.request.TenantUpdateRequest;
import com.sisa.domain.organization.dto.response.MyTenantsResponse;
import com.sisa.domain.organization.dto.response.TenantResponse;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.service.MembershipQueryService;
import com.sisa.domain.organization.service.TenantService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tenants")
@RequiredArgsConstructor
public class TenantController {
  private final MembershipQueryService membershipQueryService;
  private final TenantService tenantService;

  @GetMapping("/me")
  public ResponseEntity<MyTenantsResponse> listMine(
      @AuthenticationPrincipal AuthenticatedUser principal) {
    MyTenantsResponse response = membershipQueryService.findMyTenants(principal.userId());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  @PostMapping
  public ResponseEntity<TenantResponse> create(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @Valid @RequestBody TenantCreateRequest request) {
    principal.requireAccountScope();
    Tenant tenant = tenantService.create(principal.userId(), request.name());
    TenantResponse response =
        new TenantResponse(tenant.getId().toString(), tenant.getName(), tenant.getStatus());
    return ResponseEntity.status(HttpStatus.CREATED)
        .cacheControl(CacheControl.noStore())
        .body(response);
  }

  @GetMapping("/current")
  public ResponseEntity<TenantResponse> getCurrent(
      @AuthenticationPrincipal AuthenticatedUser principal) {
    TenantResponse response =
        tenantService.getCurrent(principal.userId(), principal.requireTenantId());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }

  @PatchMapping("/current")
  public ResponseEntity<TenantResponse> renameCurrent(
      @AuthenticationPrincipal AuthenticatedUser principal,
      @Valid @RequestBody TenantUpdateRequest request) {
    TenantResponse response =
        tenantService.renameCurrent(
            principal.userId(), principal.requireTenantId(), request.name());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
