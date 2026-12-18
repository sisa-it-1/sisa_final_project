package com.sisa.domain.dashboard.service;

import com.sisa.domain.dashboard.dto.DashboardBranchResponse;
import com.sisa.domain.dashboard.dto.DashboardResponse;
import com.sisa.domain.dashboard.repository.DashboardRepository;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.TaskRole;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardService {

  private final DashboardRepository dashboardRepository;

  public DashboardResponse getDashboard(AssignmentActor actor) {
    boolean isHqAdmin = actor.role() == TaskRole.HQ_ADMIN;
    boolean isManager = actor.role() == TaskRole.BRANCH_MANAGER;
    boolean isStaff = actor.role() == TaskRole.STAFF;

    List<DashboardBranchResponse> branches =
        dashboardRepository
            .findBranchCounts(
                actor.tenantId(),
                isHqAdmin,
                isManager,
                isStaff,
                safeIds(actor.managedBranchIds()),
                safeIds(actor.staffBranchIds()),
                actor.tenantMembershipId())
            .stream()
            .map(DashboardBranchResponse::from)
            .toList();

    return new DashboardResponse(branches);
  }

  private Set<Long> safeIds(Set<Long> ids) {
    return ids.isEmpty() ? Set.of(-1L) : ids;
  }
}
