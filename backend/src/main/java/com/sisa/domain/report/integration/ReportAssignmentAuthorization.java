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

    return requireSubmitAllowed(actor, requireAccessible(actor, assignmentId));
  }

  /** 이미 조회하거나 잠근 배정의 제출 권한을 확인한다. */
  public AssignmentView requireSubmitAllowed(AssignmentActor actor, AssignmentView view) {

    // 담당 직원 또는 지점 공통 배정의 수행자인지 확인한다.
    if (!actor.isStaff(view.branchId())
        || (view.assigneeMembershipId() != null
            && !view.assigneeMembershipId().equals(actor.tenantMembershipId()))) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), view.branchId(), BranchAction.EXECUTE_TASK);

    // 권한은 있지만 제출 가능한 상태가 아니면 409를 반환한다.
    if (!view.canSubmit()) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    return view;
  }

  /** 업무 보고 승인 및 반려 권한을 확인한다. */
  public AssignmentView requireReviewAllowed(AssignmentActor actor, Long assignmentId) {

    return requireReviewAllowed(actor, requireAccessible(actor, assignmentId));
  }

  /** 이미 조회하거나 잠근 배정의 검토 권한을 확인한다. */
  public AssignmentView requireReviewAllowed(AssignmentActor actor, AssignmentView view) {

    if (!actor.isHqAdmin() && !actor.managesBranch(view.branchId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    membershipAccess.requireBranch(
        actor.userId(), actor.tenantId(), view.branchId(), BranchAction.REVIEW_TASK);

    // 검토 권한이 있어도 현재 승인 가능한 상태인지 확인한다.
    if (!view.canReview()) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    return view;
  }
}
