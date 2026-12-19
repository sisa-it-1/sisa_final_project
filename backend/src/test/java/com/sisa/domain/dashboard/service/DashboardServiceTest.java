package com.sisa.domain.dashboard.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.dashboard.dto.DashboardBranchCount;
import com.sisa.domain.dashboard.dto.DashboardBranchResponse;
import com.sisa.domain.dashboard.dto.DashboardResponse;
import com.sisa.domain.dashboard.repository.DashboardRepository;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.TaskRole;
import com.sisa.global.error.BusinessException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {

  @Mock private DashboardRepository dashboardRepository;
  @Mock private MembershipAccess membershipAccess;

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

  @Test
  @DisplayName("관리 지점과 STAFF 지점을 함께 가진 사용자는 두 범위를 모두 조회한다")
  void mixedManagerAndStaffUsesBothScopes() {
    AssignmentActor actor =
        new AssignmentActor(
            4L, 10L, 400L, TaskRole.BRANCH_MANAGER, Set.of(1L), Set.of(2L), Set.of(1L, 2L));

    when(dashboardRepository.findBranchCounts(10L, false, true, true, Set.of(1L), Set.of(2L), 400L))
        .thenReturn(List.of());

    dashboardService.getDashboard(actor);

    assertThat(actor.isBranchManager()).isTrue();
    assertThat(actor.isStaff()).isTrue();
    verify(dashboardRepository)
        .findBranchCounts(10L, false, true, true, Set.of(1L), Set.of(2L), 400L);
  }

  @Test
  @DisplayName("허용된 지점이 없는 구성원은 센티넬 범위로만 조회하고 빈 결과를 받는다")
  void memberWithoutBranchHasNoScope() {
    AssignmentActor actor =
        new AssignmentActor(5L, 10L, 500L, TaskRole.STAFF, Set.of(), Set.of(), Set.of());

    when(dashboardRepository.findBranchCounts(
            10L, false, false, false, Set.of(-1L), Set.of(-1L), 500L))
        .thenReturn(List.of());

    DashboardResponse response = dashboardService.getDashboard(actor);

    assertThat(response.branches()).isEmpty();
    verify(dashboardRepository)
        .findBranchCounts(10L, false, false, false, Set.of(-1L), Set.of(-1L), 500L);
  }

  @Test
  @DisplayName("actor가 없으면 TASK_ACCESS_DENIED이며 아무것도 조회하지 않는다")
  void rejectsNullActor() {
    assertThatThrownBy(() -> dashboardService.getDashboard(null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));

    verifyNoInteractions(membershipAccess, dashboardRepository);
  }

  @Test
  @DisplayName("현재 멤버십 검증이 실패하면 저장소를 조회하지 않고 기존 오류를 전파한다")
  void membershipFailureStopsBeforeQuery() {
    AssignmentActor actor =
        new AssignmentActor(6L, 10L, 600L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());
    BusinessException failure = new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    doThrow(failure).when(membershipAccess).requireTenant(6L, 10L);

    assertThatThrownBy(() -> dashboardService.getDashboard(actor)).isSameAs(failure);

    verifyNoInteractions(dashboardRepository);
  }

  @Test
  @DisplayName("멤버십 재검증 후 userId가 아닌 tenantMembershipId로 집계하고 여러 지점을 순서대로 변환한다")
  void revalidatesBeforeQueryAndUsesMembershipId() {
    AssignmentActor actor =
        new AssignmentActor(7L, 10L, 700L, TaskRole.STAFF, Set.of(), Set.of(3L), Set.of(3L));
    DashboardBranchCount first = new DashboardBranchCount(3L, "서울점", 2L, 1L, 0L, 1L, 0L, 0L);
    DashboardBranchCount second = new DashboardBranchCount(8L, "부산점", 1L, 0L, 0L, 0L, 0L, 1L);

    when(dashboardRepository.findBranchCounts(
            10L, false, false, true, Set.of(-1L), Set.of(3L), 700L))
        .thenReturn(List.of(first, second));

    DashboardResponse response = dashboardService.getDashboard(actor);

    InOrder inOrder = inOrder(membershipAccess, dashboardRepository);
    inOrder.verify(membershipAccess).requireTenant(7L, 10L);
    inOrder
        .verify(dashboardRepository)
        .findBranchCounts(10L, false, false, true, Set.of(-1L), Set.of(3L), 700L);
    verifyNoMoreInteractions(membershipAccess, dashboardRepository);

    assertThat(response.branches())
        .extracting(DashboardBranchResponse::branchId, DashboardBranchResponse::completionRate)
        .containsExactly(tuple(3L, new BigDecimal("50.00")), tuple(8L, new BigDecimal("0.00")));
  }
}
