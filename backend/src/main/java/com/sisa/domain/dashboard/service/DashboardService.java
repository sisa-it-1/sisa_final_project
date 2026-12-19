package com.sisa.domain.dashboard.service;

import com.sisa.domain.dashboard.dto.DashboardBranchResponse;
import com.sisa.domain.dashboard.dto.DashboardResponse;
import com.sisa.domain.dashboard.repository.DashboardRepository;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.global.error.BusinessException;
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
  private final MembershipAccess membershipAccess;

  public DashboardResponse getDashboard(AssignmentActor actor) {
    if (actor == null) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    // Revalidate the active user, tenant and membership before any aggregation query.
    membershipAccess.requireTenant(actor.userId(), actor.tenantId());

    // Use the same scope flags as the assignment list so mixed manager/staff actors keep both.
    List<DashboardBranchResponse> branches =
        dashboardRepository
            .findBranchCounts(
                actor.tenantId(),
                actor.isHqAdmin(),
                actor.isBranchManager(),
                actor.isStaff(),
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
