package com.sisa.domain.report.integration;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.task.api.AssignmentAccess;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 보고 기능의 업무 배정 접근 권한을 검사한다. */
@Component
@RequiredArgsConstructor
public class ReportAssignmentAuthorization {

  private final AssignmentAccess assignmentAccess;
  private final MembershipAccess membershipAccess;

  /** 현재 사용자가 업무 배정에 접근할 수 있는지 확인한다. */
  public AssignmentView requireAccessible(AssignmentActor actor, Long assignmentId) {

    return assignmentAccess.requireAccessible(actor, assignmentId);
  }

  /** 업무 보고 제출 권한을 확인한다. */
  public AssignmentView requireSubmitAllowed(AssignmentActor actor, Long assignmentId) {

    AssignmentView view = requireAccessible(actor, assignmentId);

    if (!view.canSubmit()) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), view.branchId(), BranchAction.EXECUTE_TASK);

    return view;
  }

  /** 업무 보고 승인 및 반려 권한을 확인한다. */
  public AssignmentView requireReviewAllowed(AssignmentActor actor, Long assignmentId) {

    AssignmentView view = requireAccessible(actor, assignmentId);

    if (!view.canReview()) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), view.branchId(), BranchAction.REVIEW_TASK);

    return view;
  }
}
