package com.sisa.domain.report.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportRepository;
import com.sisa.domain.report.service.ReportQueryAccess.HistoryReadScope;
import com.sisa.domain.report.service.ReportQueryAccess.QueryContext;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.dto.AssignmentListResponse;
import com.sisa.domain.task.dto.AssignmentSummaryResponse;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentService;
import com.sisa.domain.task.service.TaskRole;
import com.sisa.global.error.BusinessException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReportQueryAccessAdapterTest {

  private final ReportActorResolver actorResolver = mock(ReportActorResolver.class);

  private final ReportAssignmentAuthorization authorization =
      mock(ReportAssignmentAuthorization.class);

  private final MembershipAccess membershipAccess = mock(MembershipAccess.class);

  private final AssignmentService assignmentService = mock(AssignmentService.class);

  private final ReportRepository reportRepository = mock(ReportRepository.class);

  private final ReportQueryAccessAdapter adapter =
      new ReportQueryAccessAdapter(
          actorResolver, authorization, membershipAccess, assignmentService, reportRepository);

  private final AssignmentActor staff =
      new AssignmentActor(1L, 10L, 100L, TaskRole.STAFF, Set.of(), Set.of(20L), Set.of(20L));

  private final AssignmentActor manager =
      new AssignmentActor(2L, 10L, 200L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

  /** 일반 직원은 본인 보고 이력만 조회할 수 있다. */
  @Test
  void staffReadsOwnHistory() {

    when(actorResolver.requireActor()).thenReturn(staff);
    when(authorization.requireAccessible(staff, 30L)).thenReturn(createView(30L, false));

    assertEquals(
        HistoryReadScope.OWN_ONLY,
        adapter.requireHistoryReadAllowed(new QueryContext(10L, 1L), 30L));
  }

  /** 권한 있는 관리자는 전체 보고 이력을 조회할 수 있다. */
  @Test
  void managerReadsAllHistory() {

    when(actorResolver.requireActor()).thenReturn(manager);
    when(authorization.requireAccessible(manager, 30L)).thenReturn(createView(30L, true));

    when(membershipAccess.canAccessBranch(2L, 10L, 20L, BranchAction.REVIEW_TASK)).thenReturn(true);

    assertEquals(
        HistoryReadScope.ALL, adapter.requireHistoryReadAllowed(new QueryContext(10L, 2L), 30L));
  }

  /** 본인이 작성한 보고서는 조회할 수 있다. */
  @Test
  void readsOwnReport() {

    Report report = mock(Report.class);

    when(report.getAssignmentId()).thenReturn(30L);
    when(report.getSubmittedBy()).thenReturn(1L);

    when(actorResolver.requireActor()).thenReturn(staff);
    when(authorization.requireAccessible(staff, 30L)).thenReturn(createView(30L, false));
    when(reportRepository.findByTenantIdAndId(10L, 50L)).thenReturn(Optional.of(report));

    assertDoesNotThrow(() -> adapter.requireReportReadAllowed(new QueryContext(10L, 1L), 30L, 50L));
  }

  /** 일반 직원은 다른 직원의 보고서를 조회할 수 없다. */
  @Test
  void rejectsAnotherUsersReport() {

    Report report = mock(Report.class);

    when(report.getAssignmentId()).thenReturn(30L);
    when(report.getSubmittedBy()).thenReturn(999L);

    when(actorResolver.requireActor()).thenReturn(staff);
    when(authorization.requireAccessible(staff, 30L)).thenReturn(createView(30L, false));
    when(reportRepository.findByTenantIdAndId(10L, 50L)).thenReturn(Optional.of(report));

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> adapter.requireReportReadAllowed(new QueryContext(10L, 1L), 30L, 50L));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());
  }

  /** 실제 검토 가능한 배정만 승인 대기 목록에 포함한다. */
  @Test
  void filtersReviewQueue() {

    when(actorResolver.requireActor()).thenReturn(manager);

    AssignmentListResponse result =
        new AssignmentListResponse(
            List.of(
                new AssignmentSummaryResponse(
                    30L, 40L, 20L, "Task A", TaskAssignmentStatus.IN_REVIEW, null, false),
                new AssignmentSummaryResponse(
                    31L, 41L, 20L, "Task B", TaskAssignmentStatus.IN_REVIEW, null, false)),
            0,
            100,
            2L,
            1);

    when(assignmentService.getList(manager, null, TaskAssignmentStatus.IN_REVIEW, null, 0, 100))
        .thenReturn(result);

    when(authorization.requireAccessible(manager, 30L)).thenReturn(createView(30L, true));

    when(authorization.requireAccessible(manager, 31L)).thenReturn(createView(31L, false));

    assertEquals(
        List.of(30L), adapter.findReviewableAssignmentIds(new QueryContext(10L, 2L), null));
  }

  /** 일반 직원의 승인 대기 목록 접근을 거부한다. */
  @Test
  void rejectsStaffReviewQueue() {

    when(actorResolver.requireActor()).thenReturn(staff);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> adapter.findReviewableAssignmentIds(new QueryContext(10L, 1L), null));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(assignmentService);
  }

  private AssignmentView createView(Long id, boolean canReview) {

    return new AssignmentView(
        id, 10L, 20L, 100L, TaskAssignmentStatus.IN_REVIEW, 3L, false, canReview);
  }
}
