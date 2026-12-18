package com.sisa.domain.report.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.task.api.AssignmentAccess;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.TaskRole;
import com.sisa.global.error.BusinessException;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReportAssignmentAuthorizationTest {

  private final AssignmentAccess assignmentAccess = mock(AssignmentAccess.class);

  private final MembershipAccess membershipAccess = mock(MembershipAccess.class);

  private final ReportAssignmentAuthorization authorization =
      new ReportAssignmentAuthorization(assignmentAccess, membershipAccess);

  private final AssignmentActor actor =
      new AssignmentActor(1L, 10L, 100L, TaskRole.STAFF, Set.of(), Set.of(20L), Set.of(20L));

  /** 정상적인 업무 배정 접근을 허용한다. */
  @Test
  void allowsAccessibleAssignment() {

    AssignmentView view = createView(true, false);

    when(assignmentAccess.requireAccessible(actor, 30L)).thenReturn(view);

    assertSame(view, authorization.requireAccessible(actor, 30L));
  }

  /** 제출 권한이 있는 사용자를 허용한다. */
  @Test
  void allowsSubmission() {

    AssignmentView view = createView(true, false);

    when(assignmentAccess.requireAccessible(actor, 30L)).thenReturn(view);

    assertSame(view, authorization.requireSubmitAllowed(actor, 30L));

    verify(membershipAccess).requireBranch(1L, 10L, 20L, BranchAction.EXECUTE_TASK);
  }

  /** 제출 권한이 없으면 접근을 거부한다. */
  @Test
  void rejectsForbiddenSubmission() {

    when(assignmentAccess.requireAccessible(actor, 30L)).thenReturn(createView(false, false));

    BusinessException exception =
        assertThrows(BusinessException.class, () -> authorization.requireSubmitAllowed(actor, 30L));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(membershipAccess);
  }

  /** 검토 권한이 있는 사용자를 허용한다. */
  @Test
  void allowsReview() {

    AssignmentActor reviewer =
        new AssignmentActor(2L, 10L, 200L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

    AssignmentView view = createView(false, true);

    when(assignmentAccess.requireAccessible(reviewer, 30L)).thenReturn(view);

    assertSame(view, authorization.requireReviewAllowed(reviewer, 30L));

    verify(membershipAccess).requireBranch(2L, 10L, 20L, BranchAction.REVIEW_TASK);
  }

  /** 검토 권한이 없으면 접근을 거부한다. */
  @Test
  void rejectsForbiddenReview() {

    when(assignmentAccess.requireAccessible(actor, 30L)).thenReturn(createView(false, false));

    BusinessException exception =
        assertThrows(BusinessException.class, () -> authorization.requireReviewAllowed(actor, 30L));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(membershipAccess);
  }

  /** 테스트용 업무 배정 정보를 생성한다. */
  private AssignmentView createView(boolean canSubmit, boolean canReview) {

    return new AssignmentView(
        30L, 10L, 20L, 100L, TaskAssignmentStatus.ASSIGNED, 0L, canSubmit, canReview);
  }
}
