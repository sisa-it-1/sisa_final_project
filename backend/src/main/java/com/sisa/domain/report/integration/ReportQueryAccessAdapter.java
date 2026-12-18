package com.sisa.domain.report.integration;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportRepository;
import com.sisa.domain.report.service.ReportQueryAccess;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.dto.AssignmentListResponse;
import com.sisa.domain.task.dto.AssignmentSummaryResponse;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentService;
import com.sisa.global.error.BusinessException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 보고 이력, 상세 및 승인 대기 목록의 조회 권한을 연결한다. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReportQueryAccessAdapter implements ReportQueryAccess {

  private final ReportActorResolver actorResolver;
  private final ReportAssignmentAuthorization authorization;
  private final MembershipAccess membershipAccess;
  private final AssignmentService assignmentService;
  private final ReportRepository reportRepository;

  /** 현재 인증된 조회 사용자 정보를 반환한다. */
  @Override
  public QueryContext requireReader() {

    AssignmentActor actor = actorResolver.requireActor();

    return new QueryContext(actor.tenantId(), actor.userId());
  }

  /** 보고 이력의 조회 가능 범위를 결정한다. */
  @Override
  public HistoryReadScope requireHistoryReadAllowed(QueryContext context, Long assignmentId) {

    AssignmentActor actor = requireContextActor(context);

    AssignmentView view = authorization.requireAccessible(actor, assignmentId);

    // 관리자는 허용된 배정의 전체 이력을 조회할 수 있다.
    if (canReadAll(actor, view.branchId())) {
      return HistoryReadScope.ALL;
    }

    // 일반 직원은 본인이 작성한 보고서만 조회한다.
    return HistoryReadScope.OWN_ONLY;
  }

  /** 특정 보고서 상세 조회 권한을 검사한다. */
  @Override
  public void requireReportReadAllowed(QueryContext context, Long assignmentId, Long reportId) {

    AssignmentActor actor = requireContextActor(context);

    AssignmentView view = authorization.requireAccessible(actor, assignmentId);

    // 인증된 회사에 속한 보고서만 조회한다.
    Report report =
        reportRepository
            .findByTenantIdAndId(actor.tenantId(), reportId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    if (!Objects.equals(report.getAssignmentId(), assignmentId)) {
      throw new BusinessException(ReportErrorCode.NOT_FOUND);
    }

    // 본인이 작성했거나 검토 권한이 있는 경우에만 허용한다.
    if (!Objects.equals(report.getSubmittedBy(), actor.userId())
        && !canReadAll(actor, view.branchId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }
  }

  /** 승인 대기 목록에서 검토 가능한 배정 ID를 반환한다. */
  @Override
  public List<Long> findReviewableAssignmentIds(QueryContext context, Long branchId) {

    AssignmentActor actor = requireContextActor(context);

    if (!actor.isHqAdmin() && !actor.isBranchManager()) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    if (branchId != null && !canReadAll(actor, branchId)) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    List<Long> assignmentIds = new ArrayList<>();

    int page = 0;

    while (true) {

      // 기존 업무 배정 목록 조회 API를 재사용한다.
      AssignmentListResponse result =
          assignmentService.getList(
              actor, branchId, TaskAssignmentStatus.IN_REVIEW, null, page, 100);

      for (AssignmentSummaryResponse item : result.items()) {

        // 검토할 수 없는 지점의 업무는 제외한다.
        if (!actor.managesBranch(item.branchId())) {
          continue;
        }

        AssignmentView view = authorization.requireAccessible(actor, item.id());

        // 현재 상태와 실제 검토 권한을 최종 확인한다.
        if (view.canReview()) {
          assignmentIds.add(view.assignmentId());
        }
      }

      page++;

      if (page >= result.totalPages()) {
        break;
      }
    }

    return List.copyOf(assignmentIds);
  }

  /** 과거 이력을 포함한 전체 보고 조회 권한을 확인한다. */
  private boolean canReadAll(AssignmentActor actor, Long branchId) {

    return actor.managesBranch(branchId)
        && membershipAccess.canAccessBranch(
            actor.userId(), actor.tenantId(), branchId, BranchAction.REVIEW_TASK);
  }

  /** 조회 과정에서 동일한 인증 사용자인지 확인한다. */
  private AssignmentActor requireContextActor(QueryContext context) {

    AssignmentActor actor = actorResolver.requireActor();

    if (context == null
        || !Objects.equals(actor.tenantId(), context.tenantId())
        || !Objects.equals(actor.userId(), context.userId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    return actor;
  }
}
