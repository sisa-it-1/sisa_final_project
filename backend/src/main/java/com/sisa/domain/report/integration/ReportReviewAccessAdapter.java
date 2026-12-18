package com.sisa.domain.report.integration;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportReviewAccess;
import com.sisa.domain.task.api.AssignmentMutationAccess;
import com.sisa.domain.task.api.AssignmentTransitions;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.global.error.BusinessException;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 보고서 승인 및 반려를 업무 배정 도메인과 연결한다. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReportReviewAccessAdapter implements ReportReviewAccess {

  private final ReportActorResolver actorResolver;
  private final ReportAssignmentAuthorization authorization;
  private final AssignmentMutationAccess mutationAccess;
  private final AssignmentTransitions assignmentTransitions;

  /** 현재 로그인 사용자가 검토 가능한 관리자인지 확인한다. */
  @Override
  public ReviewContext requireReviewer() {

    AssignmentActor actor = actorResolver.requireActor();

    if (!actor.isHqAdmin() && !actor.isBranchManager()) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    return new ReviewContext(actor.tenantId(), actor.userId());
  }

  /** 업무 및 배정을 잠그고 검토 권한과 버전을 확인한다. */
  @Override
  public LockedReview lockForReview(ReviewContext context, Long assignmentId) {

    AssignmentActor actor = requireContextActor(context);

    // Task → Assignment 순서로 잠금을 획득한다.
    AssignmentView view = mutationAccess.requireForMutation(actor, assignmentId);

    authorization.requireReviewAllowed(actor, view);

    if (view.version() == null) {

      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    return new LockedReview(AssignmentReviewState.valueOf(view.status().name()), view.version());
  }

  /** 업무 배정을 승인 상태로 변경한다. */
  @Override
  public void markApproved(ReviewContext context, Long assignmentId, long assignmentVersion) {

    AssignmentActor actor = requireContextActor(context);

    assignmentTransitions.transition(
        actor,
        assignmentId,
        TaskAssignmentStatus.IN_REVIEW,
        TaskAssignmentStatus.APPROVED,
        assignmentVersion);
  }

  /** 업무 배정을 반려 상태로 변경한다. */
  @Override
  public void markRejected(ReviewContext context, Long assignmentId, long assignmentVersion) {

    AssignmentActor actor = requireContextActor(context);

    assignmentTransitions.transition(
        actor,
        assignmentId,
        TaskAssignmentStatus.IN_REVIEW,
        TaskAssignmentStatus.REJECTED,
        assignmentVersion);
  }

  /** 검토 과정에서 동일한 인증 사용자임을 확인한다. */
  private AssignmentActor requireContextActor(ReviewContext context) {

    AssignmentActor actor = actorResolver.requireActor();

    if (context == null
        || !Objects.equals(actor.userId(), context.userId())
        || !Objects.equals(actor.tenantId(), context.tenantId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    return actor;
  }
}
