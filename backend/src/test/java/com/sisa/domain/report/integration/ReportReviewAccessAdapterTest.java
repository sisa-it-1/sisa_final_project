package com.sisa.domain.report.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportReviewAccess.AssignmentReviewState;
import com.sisa.domain.report.service.ReportReviewAccess.LockedReview;
import com.sisa.domain.report.service.ReportReviewAccess.ReviewContext;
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

class ReportReviewAccessAdapterTest {

  private final ReportActorResolver actorResolver = mock(ReportActorResolver.class);

  private final ReportAssignmentAuthorization authorization =
      mock(ReportAssignmentAuthorization.class);

  private final AssignmentMutationAccess mutationAccess = mock(AssignmentMutationAccess.class);

  private final AssignmentTransitions transitions = mock(AssignmentTransitions.class);

  private final ReportReviewAccessAdapter adapter =
      new ReportReviewAccessAdapter(actorResolver, authorization, mutationAccess, transitions);

  private final AssignmentActor reviewer =
      new AssignmentActor(2L, 10L, 200L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

  private final ReviewContext context = new ReviewContext(10L, 2L);

  /** 관리자의 검토를 허용한다. */
  @Test
  void allowsReviewer() {

    when(actorResolver.requireActor()).thenReturn(reviewer);

    assertEquals(context, adapter.requireReviewer());
  }

  /** 일반 직원의 검토 요청을 거부한다. */
  @Test
  void rejectsStaffReviewer() {

    AssignmentActor staff =
        new AssignmentActor(1L, 10L, 100L, TaskRole.STAFF, Set.of(), Set.of(20L), Set.of(20L));

    when(actorResolver.requireActor()).thenReturn(staff);

    BusinessException exception = assertThrows(BusinessException.class, adapter::requireReviewer);

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());
  }

  /** 업무 배정 잠금 후 검토 권한과 버전을 검사한다. */
  @Test
  void locksForReview() {

    AssignmentView view =
        new AssignmentView(30L, 10L, 20L, 100L, TaskAssignmentStatus.IN_REVIEW, 5L, false, true);

    when(actorResolver.requireActor()).thenReturn(reviewer);

    when(mutationAccess.requireForMutation(reviewer, 30L)).thenReturn(view);

    LockedReview result = adapter.lockForReview(context, 30L);

    assertEquals(AssignmentReviewState.IN_REVIEW, result.state());
    assertEquals(5L, result.version());

    InOrder order = inOrder(mutationAccess, authorization);

    order.verify(mutationAccess).requireForMutation(reviewer, 30L);
    order.verify(authorization).requireReviewAllowed(reviewer, view);
  }

  /** 업무 배정을 승인 상태로 변경한다. */
  @Test
  void marksApproved() {

    when(actorResolver.requireActor()).thenReturn(reviewer);

    adapter.markApproved(context, 30L, 5L);

    verify(transitions)
        .transition(
            reviewer, 30L, TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 5L);
  }

  /** 업무 배정을 반려 상태로 변경한다. */
  @Test
  void marksRejected() {

    when(actorResolver.requireActor()).thenReturn(reviewer);

    adapter.markRejected(context, 30L, 5L);

    verify(transitions)
        .transition(
            reviewer, 30L, TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.REJECTED, 5L);
  }

  /** 다른 회사의 검토 컨텍스트를 거부한다. */
  @Test
  void rejectsDifferentTenant() {

    when(actorResolver.requireActor()).thenReturn(reviewer);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> adapter.markApproved(new ReviewContext(999L, 2L), 30L, 5L));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(transitions);
  }

  @Test
  void allowsBranchManagerReviewer() {

    AssignmentActor manager =
        new AssignmentActor(
            3L, 10L, 300L, TaskRole.BRANCH_MANAGER, Set.of(20L), Set.of(), Set.of(20L));

    when(actorResolver.requireActor()).thenReturn(manager);

    assertEquals(new ReviewContext(10L, 3L), adapter.requireReviewer());
  }

  @Test
  void rejectsForeignUserReviewContext() {

    assertRejectedContext(new ReviewContext(10L, 999L));
  }

  @Test
  void rejectsNullReviewContext() {

    assertRejectedContext(null);
  }

  @Test
  void rejectsMissingLockedReviewVersion() {

    AssignmentView view =
        new AssignmentView(30L, 10L, 20L, 100L, TaskAssignmentStatus.IN_REVIEW, null, false, true);

    when(actorResolver.requireActor()).thenReturn(reviewer);

    when(mutationAccess.requireForMutation(reviewer, 30L)).thenReturn(view);

    BusinessException exception =
        assertThrows(BusinessException.class, () -> adapter.lockForReview(context, 30L));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());

    verify(authorization).requireReviewAllowed(reviewer, view);
    verifyNoInteractions(transitions);
  }

  private void assertRejectedContext(ReviewContext invalidContext) {

    when(actorResolver.requireActor()).thenReturn(reviewer);

    BusinessException lockFailure =
        assertThrows(BusinessException.class, () -> adapter.lockForReview(invalidContext, 30L));

    BusinessException approvalFailure =
        assertThrows(BusinessException.class, () -> adapter.markApproved(invalidContext, 30L, 5L));

    BusinessException rejectionFailure =
        assertThrows(BusinessException.class, () -> adapter.markRejected(invalidContext, 30L, 5L));

    assertEquals(ReportErrorCode.FORBIDDEN, lockFailure.getErrorCode());

    assertEquals(ReportErrorCode.FORBIDDEN, approvalFailure.getErrorCode());

    assertEquals(ReportErrorCode.FORBIDDEN, rejectionFailure.getErrorCode());

    verifyNoInteractions(mutationAccess, authorization, transitions);
  }
}
