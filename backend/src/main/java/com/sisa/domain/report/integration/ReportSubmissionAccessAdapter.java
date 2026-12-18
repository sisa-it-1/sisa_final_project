package com.sisa.domain.report.integration;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportSubmissionAccess;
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

/** 보고 제출 및 재제출을 업무 배정 도메인과 연결한다. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReportSubmissionAccessAdapter implements ReportSubmissionAccess {

  private final ReportActorResolver actorResolver;
  private final ReportAssignmentAuthorization authorization;
  private final AssignmentMutationAccess mutationAccess;
  private final AssignmentTransitions assignmentTransitions;

  /** 업무와 배정을 잠그고 제출 권한을 검사한다. */
  @Override
  public SubmissionContext lockForSubmission(Long assignmentId) {

    // 현재 인증된 사용자 정보를 조회한다.
    AssignmentActor actor = actorResolver.requireActor();

    // 정식 T07 API로 Task → Assignment 순서로 잠근다.
    AssignmentView view = mutationAccess.requireForMutation(actor, assignmentId);

    // 잠금 상태의 업무 배정에 대해 제출 권한을 확인한다.
    authorization.requireSubmitAllowed(actor, view);

    // 업무 배정 상태를 보고 도메인의 상태로 변환한다.
    SubmissionState state =
        switch (view.status()) {
          case ASSIGNED -> SubmissionState.ASSIGNED;
          case REJECTED -> SubmissionState.REJECTED;
          default -> throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
        };

    if (view.version() == null) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    return new SubmissionContext(
        actor.tenantId(), actor.userId(), assignmentId, view.version(), state);
  }

  /** 보고 제출 완료 후 업무를 승인 대기 상태로 변경한다. */
  @Override
  public void markInReview(SubmissionContext context) {

    AssignmentActor actor = actorResolver.requireActor();

    // 최초 제출 권한 확인 시점과 동일한 사용자인지 확인한다.
    if (context == null
        || !Objects.equals(actor.userId(), context.userId())
        || !Objects.equals(actor.tenantId(), context.tenantId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    // 최초 제출과 재제출의 기존 상태를 구분한다.
    TaskAssignmentStatus expected =
        switch (context.state()) {
          case ASSIGNED -> TaskAssignmentStatus.ASSIGNED;
          case REJECTED -> TaskAssignmentStatus.REJECTED;
        };

    // 동일한 트랜잭션에서 업무 배정 상태를 변경한다.
    assignmentTransitions.transition(
        actor, context.assignmentId(), expected, TaskAssignmentStatus.IN_REVIEW, context.version());
  }
}
