package com.sisa.domain.dashboard.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sisa.domain.dashboard.dto.DashboardBranchCount;
import com.sisa.domain.dashboard.dto.DashboardResponse;
import com.sisa.domain.dashboard.repository.DashboardRepository;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.TaskRole;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {

  @Mock private DashboardRepository dashboardRepository;

  @InjectMocks private DashboardService dashboardService;

  @Test
  @DisplayName("HQ_ADMIN은 전체 지점 대시보드를 조회한다")
  void hqAdminCanGetAllBranchDashboard() {
    AssignmentActor actor =
        new AssignmentActor(1L, 10L, 100L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());
    DashboardBranchCount count = new DashboardBranchCount(1L, "서울점", 5L, 1L, 1L, 2L, 1L, 0L);

    when(dashboardRepository.findBranchCounts(
            10L, true, false, false, Set.of(-1L), Set.of(-1L), 100L))
        .thenReturn(List.of(count));

    DashboardResponse response = dashboardService.getDashboard(actor);

    assertThat(response.branches()).hasSize(1);
    assertThat(response.branches().get(0).branchName()).isEqualTo("서울점");
    assertThat(response.branches().get(0).completionRate()).isEqualByComparingTo("40.00");

    verify(dashboardRepository)
        .findBranchCounts(10L, true, false, false, Set.of(-1L), Set.of(-1L), 100L);
  }

  @Test
  @DisplayName("BRANCH_MANAGER는 관리 지점 범위로 조회한다")
  void branchManagerCanGetManagedBranchDashboard() {
    AssignmentActor actor =
        new AssignmentActor(
            2L, 10L, 200L, TaskRole.BRANCH_MANAGER, Set.of(1L, 2L), Set.of(), Set.of(1L, 2L));

    when(dashboardRepository.findBranchCounts(
            10L, false, true, false, Set.of(1L, 2L), Set.of(-1L), 200L))
        .thenReturn(List.of());

    DashboardResponse response = dashboardService.getDashboard(actor);

    assertThat(response.branches()).isEmpty();
    verify(dashboardRepository)
        .findBranchCounts(10L, false, true, false, Set.of(1L, 2L), Set.of(-1L), 200L);
  }

  @Test
  @DisplayName("STAFF는 소속 지점 범위로 조회한다")
  void staffCanGetStaffBranchDashboard() {
    AssignmentActor actor =
        new AssignmentActor(3L, 10L, 300L, TaskRole.STAFF, Set.of(), Set.of(3L), Set.of(3L));

    when(dashboardRepository.findBranchCounts(
            10L, false, false, true, Set.of(-1L), Set.of(3L), 300L))
        .thenReturn(List.of());

    DashboardResponse response = dashboardService.getDashboard(actor);

    assertThat(response.branches()).isEmpty();
    verify(dashboardRepository)
        .findBranchCounts(10L, false, false, true, Set.of(-1L), Set.of(3L), 300L);
  }
}
