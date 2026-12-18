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

  private final AssignmentActor staff =
      new AssignmentActor(1L, 10L, 100L, TaskRole.STAFF, Set.of(), Set.of(20L), Set.of(20L));

  private final AssignmentActor reviewer =
      new AssignmentActor(2L, 10L, 200L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

  /** 정상적인 업무 배정 접근을 허용한다. */
  @Test
  void allowsAccessibleAssignment() {

    AssignmentView view = createView(100L, true, false);

    when(assignmentAccess.requireAccessible(staff, 30L)).thenReturn(view);

    assertSame(view, authorization.requireAccessible(staff, 30L));
  }

  /** 제출 권한이 있는 직원을 허용한다. */
  @Test
  void allowsSubmission() {

    AssignmentView view = createView(100L, true, false);

    when(assignmentAccess.requireAccessible(staff, 30L)).thenReturn(view);

    assertSame(view, authorization.requireSubmitAllowed(staff, 30L));

    verify(membershipAccess).requireBranch(1L, 10L, 20L, BranchAction.EXECUTE_TASK);
  }

  /** 다른 직원에게 배정된 업무는 제출할 수 없다. */
  @Test
  void rejectsForbiddenSubmission() {

    AssignmentView view = createView(999L, false, false);

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> authorization.requireSubmitAllowed(staff, view));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(membershipAccess);
  }

  /** 제출 권한이 있지만 상태가 적절하지 않으면 409를 반환한다. */
  @Test
  void rejectsSubmissionStateConflict() {

    AssignmentView view = createView(100L, false, false);

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> authorization.requireSubmitAllowed(staff, view));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());

    verify(membershipAccess).requireBranch(1L, 10L, 20L, BranchAction.EXECUTE_TASK);
  }

  /** 관리자에게 검토를 허용한다. */
  @Test
  void allowsReview() {

    AssignmentView view = createView(100L, false, true);

    when(assignmentAccess.requireAccessible(reviewer, 30L)).thenReturn(view);

    assertSame(view, authorization.requireReviewAllowed(reviewer, 30L));

    verify(membershipAccess).requireBranch(2L, 10L, 20L, BranchAction.REVIEW_TASK);
  }

  /** 일반 직원의 검토 요청을 거부한다. */
  @Test
  void rejectsForbiddenReview() {

    AssignmentView view = createView(100L, false, false);

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> authorization.requireReviewAllowed(staff, view));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(membershipAccess);
  }

  /** 검토 권한은 있지만 상태가 적절하지 않으면 409를 반환한다. */
  @Test
  void rejectsReviewStateConflict() {

    AssignmentView view = createView(100L, false, false);

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> authorization.requireReviewAllowed(reviewer, view));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());

    verify(membershipAccess).requireBranch(2L, 10L, 20L, BranchAction.REVIEW_TASK);
  }

  /** 테스트용 업무 배정 정보를 생성한다. */
  private AssignmentView createView(Long assigneeId, boolean canSubmit, boolean canReview) {

    return new AssignmentView(
        30L,
        10L,
        20L,
        assigneeId,
        canReview ? TaskAssignmentStatus.IN_REVIEW : TaskAssignmentStatus.ASSIGNED,
        0L,
        canSubmit,
        canReview);
  }

  @Test
  void allowsBranchWideSubmission() {

    AssignmentView view = createView(null, true, false);

    assertSame(view, authorization.requireSubmitAllowed(staff, view));

    verify(membershipAccess).requireBranch(1L, 10L, 20L, BranchAction.EXECUTE_TASK);
  }

  @Test
  void allowsManagerOfTargetBranch() {

    AssignmentActor manager =
        new AssignmentActor(
            3L, 10L, 300L, TaskRole.BRANCH_MANAGER, Set.of(20L), Set.of(), Set.of(20L));

    AssignmentView view = createView(100L, false, true);

    assertSame(view, authorization.requireReviewAllowed(manager, view));

    verify(membershipAccess).requireBranch(3L, 10L, 20L, BranchAction.REVIEW_TASK);
  }

  @Test
  void rejectsManagerOfAnotherBranch() {

    AssignmentActor manager =
        new AssignmentActor(
            3L, 10L, 300L, TaskRole.BRANCH_MANAGER, Set.of(99L), Set.of(), Set.of(99L));

    AssignmentView view = createView(100L, false, true);

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> authorization.requireReviewAllowed(manager, view));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(membershipAccess);
  }

  @Test
  void executePermissionFailurePrecedesStateConflict() {

    AssignmentView view = createView(100L, false, false);

    BusinessException denied = new BusinessException(ReportErrorCode.FORBIDDEN);

    doThrow(denied).when(membershipAccess).requireBranch(1L, 10L, 20L, BranchAction.EXECUTE_TASK);

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> authorization.requireSubmitAllowed(staff, view));

    assertSame(denied, exception);
  }

  @Test
  void reviewPermissionFailurePrecedesStateConflict() {

    AssignmentView view = createView(100L, false, false);

    BusinessException denied = new BusinessException(ReportErrorCode.FORBIDDEN);

    doThrow(denied).when(membershipAccess).requireBranch(2L, 10L, 20L, BranchAction.REVIEW_TASK);

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> authorization.requireReviewAllowed(reviewer, view));

    assertSame(denied, exception);
  }
}
