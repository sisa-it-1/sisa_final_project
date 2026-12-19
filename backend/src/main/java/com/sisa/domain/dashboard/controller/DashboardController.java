package com.sisa.domain.dashboard.controller;

import com.sisa.domain.dashboard.dto.DashboardResponse;
import com.sisa.domain.dashboard.service.DashboardService;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.global.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tenants/{tenantId}/dashboard")
@RequiredArgsConstructor
public class DashboardController {

  private final AssignmentActorResolver dashboardActorResolver;
  private final DashboardService dashboardService;

  @GetMapping
  public ResponseEntity<DashboardResponse> getDashboard(
      @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable Long tenantId) {

    AssignmentActor actor = dashboardActorResolver.resolve(principal, tenantId);
    DashboardResponse response = dashboardService.getDashboard(actor);

    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}
