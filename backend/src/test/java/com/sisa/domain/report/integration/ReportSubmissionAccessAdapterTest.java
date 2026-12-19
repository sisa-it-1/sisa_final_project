package com.sisa.domain.report.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportSubmissionAccess.SubmissionContext;
import com.sisa.domain.report.service.ReportSubmissionAccess.SubmissionState;
import com.sisa.domain.task.api.AssignmentMutationAccess;
import com.sisa.domain.task.api.AssignmentTransitions;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.TaskRole;
import com.sisa.global.error.BusinessException;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class ReportSubmissionAccessAdapterTest {

  private final ReportActorResolver actorResolver = mock(ReportActorResolver.class);

  private final ReportAssignmentAuthorization authorization =
      mock(ReportAssignmentAuthorization.class);

  private final AssignmentMutationAccess mutationAccess = mock(AssignmentMutationAccess.class);

  private final AssignmentTransitions transitions = mock(AssignmentTransitions.class);

  private final ReportSubmissionAccessAdapter adapter =
      new ReportSubmissionAccessAdapter(actorResolver, authorization, mutationAccess, transitions);

  private final AssignmentActor actor =
      new AssignmentActor(1L, 10L, 100L, TaskRole.STAFF, Set.of(), Set.of(20L), Set.of(20L));

  /** 최초 제출 시 잠금 후 권한을 검사한다. */
  @Test
  void locksForSubmission() {

    AssignmentView view = createView(TaskAssignmentStatus.ASSIGNED);

    when(actorResolver.requireActor()).thenReturn(actor);
    when(mutationAccess.requireForMutation(actor, 30L)).thenReturn(view);

    SubmissionContext result = adapter.lockForSubmission(30L);

    assertEquals(10L, result.tenantId());
    assertEquals(1L, result.userId());
    assertEquals(30L, result.assignmentId());
    assertEquals(3L, result.version());
    assertEquals(SubmissionState.ASSIGNED, result.state());

    InOrder order = inOrder(mutationAccess, authorization);

    order.verify(mutationAccess).requireForMutation(actor, 30L);
    order.verify(authorization).requireSubmitAllowed(actor, view);
  }

  /** 반려된 업무의 재제출을 확인한다. */
  @Test
  void locksForResubmission() {

    AssignmentView view = createView(TaskAssignmentStatus.REJECTED);

    when(actorResolver.requireActor()).thenReturn(actor);
    when(mutationAccess.requireForMutation(actor, 30L)).thenReturn(view);

    SubmissionContext result = adapter.lockForSubmission(30L);

    assertEquals(SubmissionState.REJECTED, result.state());
  }

  /** 최초 제출 완료 후 업무 상태를 변경한다. */
  @Test
  void marksAssignedInReview() {

    when(actorResolver.requireActor()).thenReturn(actor);

    adapter.markInReview(new SubmissionContext(10L, 1L, 30L, 3L, SubmissionState.ASSIGNED));

    verify(transitions)
        .transition(actor, 30L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 3L);
  }

  /** 재제출 완료 후 업무 상태를 변경한다. */
  @Test
  void marksRejectedInReview() {

    when(actorResolver.requireActor()).thenReturn(actor);

    adapter.markInReview(new SubmissionContext(10L, 1L, 30L, 3L, SubmissionState.REJECTED));

    verify(transitions)
        .transition(actor, 30L, TaskAssignmentStatus.REJECTED, TaskAssignmentStatus.IN_REVIEW, 3L);
  }

  /** 다른 사용자의 제출 컨텍스트를 통한 상태 변경을 거부한다. */
  @Test
  void rejectsDifferentUser() {

    when(actorResolver.requireActor()).thenReturn(actor);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () ->
                adapter.markInReview(
                    new SubmissionContext(10L, 999L, 30L, 3L, SubmissionState.ASSIGNED)));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(transitions);
  }

  /** 테스트용 업무 배정 정보를 반환한다. */
  private AssignmentView createView(TaskAssignmentStatus status) {

    return new AssignmentView(30L, 10L, 20L, 100L, status, 3L, true, false);
  }

  @Test
  void rejectsForeignTenantSubmissionContext() {

    when(actorResolver.requireActor()).thenReturn(actor);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () ->
                adapter.markInReview(
                    new SubmissionContext(999L, 1L, 30L, 3L, SubmissionState.ASSIGNED)));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(transitions);
  }

  @Test
  void rejectsNullSubmissionContext() {

    when(actorResolver.requireActor()).thenReturn(actor);

    BusinessException exception =
        assertThrows(BusinessException.class, () -> adapter.markInReview(null));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(transitions);
  }

  @Test
  void rejectsUnsupportedAssignmentStatuses() {

    when(actorResolver.requireActor()).thenReturn(actor);

    for (TaskAssignmentStatus status :
        Set.of(
            TaskAssignmentStatus.IN_REVIEW,
            TaskAssignmentStatus.APPROVED,
            TaskAssignmentStatus.CANCELLED)) {

      AssignmentView view = createView(status);

      when(mutationAccess.requireForMutation(actor, 30L)).thenReturn(view);

      BusinessException exception =
          assertThrows(BusinessException.class, () -> adapter.lockForSubmission(30L));

      assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());

      verify(authorization).requireSubmitAllowed(actor, view);
    }

    verifyNoInteractions(transitions);
  }

  @Test
  void rejectsMissingLockedAssignmentVersion() {

    AssignmentView view =
        new AssignmentView(30L, 10L, 20L, 100L, TaskAssignmentStatus.ASSIGNED, null, true, false);

    when(actorResolver.requireActor()).thenReturn(actor);

    when(mutationAccess.requireForMutation(actor, 30L)).thenReturn(view);

    BusinessException exception =
        assertThrows(BusinessException.class, () -> adapter.lockForSubmission(30L));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());

    verify(authorization).requireSubmitAllowed(actor, view);
    verifyNoInteractions(transitions);
  }
}
