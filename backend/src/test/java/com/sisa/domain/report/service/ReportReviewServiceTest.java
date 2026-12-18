package com.sisa.domain.report.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.report.dto.request.ReportApproveRequest;
import com.sisa.domain.report.dto.request.ReportRejectRequest;
import com.sisa.domain.report.dto.response.ReviewResponse;
import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportRepository;
import com.sisa.domain.report.service.ReportReviewAccess.AssignmentReviewState;
import com.sisa.domain.report.service.ReportReviewAccess.LockedReview;
import com.sisa.domain.report.service.ReportReviewAccess.ReviewContext;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

/** 업무 보고서 승인 및 반려 서비스 테스트 (RPT-API-08~09). */
class ReportReviewServiceTest {

  private ReportRepository repository;
  private ReportReviewAccess reviewAccess;
  private ReportReviewService service;
  private NotificationCreationService notificationCreationService;

  // 테스트에서 사용할 회사 및 사용자 정보
  private static final Long TENANT_ID = 1L;
  private static final Long SUBMITTER_ID = 10L;
  private static final Long REVIEWER_ID = 20L;

  // 업무 배정 및 보고서 ID
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long REPORT_ID = 701L;

  // 최초 보고서의 버전
  private static final Long VERSION = 0L;
  private static final long ASSIGNMENT_VERSION = 3L;

  // 테스트 기준 시각
  private static final Instant NOW = Instant.parse("2026-12-14T02:30:00Z");

  private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

  private static final ReviewContext CONTEXT = new ReviewContext(TENANT_ID, REVIEWER_ID);

  private static final String REJECTION_REASON = "사진을 다시 확인해 주세요.";

  /** 각 테스트 실행 전에 필요한 객체를 초기화한다. */
  @BeforeEach
  void setUp() {

    repository = mock(ReportRepository.class);
    reviewAccess = mock(ReportReviewAccess.class);
    notificationCreationService = mock(NotificationCreationService.class);

    service =
        new ReportReviewService(
            repository,
            reviewAccess,
            Clock.fixed(NOW, ZoneOffset.UTC),
            notificationCreationService);
  }

  @Test
  @DisplayName("정상적으로 업무 보고서를 승인한다")
  void approveReport() {

    Report report = createSubmittedReport();

    mockReview(report);
    mockVersionUpdate(report);

    ReviewResponse response = service.approve(REPORT_ID, new ReportApproveRequest(VERSION));

    // 보고서의 승인 상태를 검사한다.
    assertEquals(ReportStatus.APPROVED, report.getStatus());

    assertEquals(REVIEWER_ID, report.getReviewedBy());

    assertEquals(NOW_UTC, report.getReviewedAt());

    assertNull(report.getRejectionReason());

    // 반환된 응답 DTO의 내용을 검사한다.
    assertEquals("701", response.id());

    assertEquals(ReportStatus.APPROVED, response.status());

    assertEquals("APPROVED", response.assignmentStatus());

    assertEquals("20", response.reviewedBy());
    assertEquals(NOW, response.reviewedAt());
    assertEquals(1L, response.version());
    assertNull(response.rejectionReason());

    // 업무 배정 상태도 승인으로 변경되어야 한다.
    verify(reviewAccess).markApproved(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);

    verify(reviewAccess, never()).markRejected(any(ReviewContext.class), anyLong(), anyLong());

    verify(repository).flush();
    verify(notificationCreationService)
        .notifyReportReviewed(
            TENANT_ID,
            SUBMITTER_ID,
            ASSIGNMENT_ID,
            REPORT_ID,
            NotificationEventType.REPORT_APPROVED);
  }

  @Test
  @DisplayName("정상적으로 업무 보고서를 반려한다")
  void rejectReport() {

    Report report = createSubmittedReport();

    mockReview(report);
    mockVersionUpdate(report);

    ReviewResponse response =
        service.reject(REPORT_ID, new ReportRejectRequest(REJECTION_REASON, VERSION));

    assertEquals(ReportStatus.REJECTED, report.getStatus());

    assertEquals(REVIEWER_ID, report.getReviewedBy());

    assertEquals(REJECTION_REASON, report.getRejectionReason());

    assertEquals("701", response.id());

    assertEquals(ReportStatus.REJECTED, response.status());

    assertEquals("REJECTED", response.assignmentStatus());

    assertEquals("20", response.reviewedBy());
    assertEquals(NOW, response.reviewedAt());
    assertEquals(1L, response.version());

    assertEquals(REJECTION_REASON, response.rejectionReason());

    // 업무 배정 상태도 반려로 변경되어야 한다.
    verify(reviewAccess).markRejected(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);

    verify(reviewAccess, never()).markApproved(any(ReviewContext.class), anyLong(), anyLong());

    verify(repository).flush();
    verify(notificationCreationService)
        .notifyReportReviewed(
            TENANT_ID,
            SUBMITTER_ID,
            ASSIGNMENT_ID,
            REPORT_ID,
            NotificationEventType.REPORT_REJECTED);
  }

  @Test
  @DisplayName("잘못된 보고서 ID는 승인할 수 없다")
  void invalidReportId() {

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> service.approve(0L, new ReportApproveRequest(VERSION)));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());

    verifyNoInteractions(repository, reviewAccess);
  }

  @Test
  @DisplayName("승인 요청에 버전이 누락되면 처리할 수 없다")
  void missingVersion() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> service.approve(REPORT_ID, new ReportApproveRequest(null)));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());

    verifyNoInteractions(repository, reviewAccess);
  }

  @Test
  @DisplayName("반려 사유가 공백이면 반려할 수 없다")
  void blankRejectionReason() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> service.reject(REPORT_ID, new ReportRejectRequest("   ", VERSION)));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());

    verifyNoInteractions(repository, reviewAccess);
  }

  @Test
  @DisplayName("반려 사유가 1000자를 초과하면 반려할 수 없다")
  void tooLongRejectionReason() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> service.reject(REPORT_ID, new ReportRejectRequest("가".repeat(1001), VERSION)));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());

    verifyNoInteractions(repository, reviewAccess);
  }

  @Test
  @DisplayName("유효하지 않은 검토자 정보로 보고서를 처리할 수 없다")
  void invalidReviewer() {

    when(reviewAccess.requireReviewer()).thenReturn(null);

    assertApproveError(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("존재하지 않는 보고서는 승인할 수 없다")
  void reportNotFound() {

    when(reviewAccess.requireReviewer()).thenReturn(CONTEXT);

    when(repository.findAssignmentId(TENANT_ID, REPORT_ID)).thenReturn(Optional.empty());

    assertApproveError(ReportErrorCode.NOT_FOUND);

    verify(reviewAccess, never()).lockForReview(any(ReviewContext.class), anyLong());

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("다른 회사의 보고서는 승인할 수 없다")
  void crossTenantReport() {

    ReviewContext otherTenant = new ReviewContext(2L, REVIEWER_ID);

    when(reviewAccess.requireReviewer()).thenReturn(otherTenant);

    when(repository.findAssignmentId(2L, REPORT_ID)).thenReturn(Optional.empty());

    assertApproveError(ReportErrorCode.NOT_FOUND);

    // 인증된 회사 ID를 기준으로만 조회한다.
    verify(repository).findAssignmentId(2L, REPORT_ID);

    verify(repository, never()).findAssignmentId(TENANT_ID, REPORT_ID);

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("업무 검토 권한이 없으면 승인할 수 없다")
  void reviewForbidden() {

    Report report = createSubmittedReport();

    mockReview(report);

    when(reviewAccess.lockForReview(CONTEXT, ASSIGNMENT_ID))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    assertApproveError(ReportErrorCode.FORBIDDEN);

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("본인이 제출한 보고서는 직접 승인할 수 없다")
  void selfApprovalForbidden() {

    Report report = createSubmittedReport();

    // 보고서 작성자와 검토자가 동일한 상황을 재현한다.
    ReflectionTestUtils.setField(report, "submittedBy", REVIEWER_ID);

    mockReview(report);

    assertApproveError(ReportErrorCode.FORBIDDEN);

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("업무 배정이 검토 대기 상태가 아니면 승인할 수 없다")
  void invalidAssignmentState() {

    Report report = createSubmittedReport();

    mockReview(report);

    when(reviewAccess.lockForReview(CONTEXT, ASSIGNMENT_ID))
        .thenReturn(new LockedReview(AssignmentReviewState.ASSIGNED, ASSIGNMENT_VERSION));

    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    verify(repository, never())
        .findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(anyLong(), anyLong());

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("최신 회차가 아닌 보고서는 승인할 수 없다")
  void outdatedReport() {

    Report latestReport = createSubmittedReport();

    // 요청한 보고서보다 최신 회차가 존재하는 상황을 재현한다.
    ReflectionTestUtils.setField(latestReport, "id", 702L);

    ReflectionTestUtils.setField(latestReport, "revisionNo", 2);

    mockReview(latestReport);

    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("이미 승인된 보고서는 다시 승인할 수 없다")
  void alreadyApprovedReport() {

    Report report = createSubmittedReport();

    report.approve(REVIEWER_ID, NOW_UTC);

    mockReview(report);

    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("이미 반려된 보고서는 다시 승인할 수 없다")
  void alreadyRejectedReport() {

    Report report = createSubmittedReport();

    report.reject(REVIEWER_ID, NOW_UTC, REJECTION_REASON);

    mockReview(report);

    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("보고서 버전이 일치하지 않으면 승인할 수 없다")
  void versionMismatch() {

    Report report = createSubmittedReport();

    // 다른 사용자가 먼저 보고서를 수정한 상황을 재현한다.
    ReflectionTestUtils.setField(report, "version", 1L);

    mockReview(report);

    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("보고서 버전이 일치하지 않으면 반려할 수 없다")
  void rejectVersionMismatch() {

    Report report = createSubmittedReport();

    ReflectionTestUtils.setField(report, "version", 1L);

    mockReview(report);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> service.reject(REPORT_ID, new ReportRejectRequest(REJECTION_REASON, VERSION)));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());

    verifyNoStateTransition();
  }

  @Test
  @DisplayName("업무 배정 상태 변경에 실패하면 성공 응답을 반환하지 않는다")
  void assignmentTransitionFailure() {

    Report report = createSubmittedReport();

    mockReview(report);

    doThrow(new BusinessException(ReportErrorCode.STATE_CONFLICT))
        .when(reviewAccess)
        .markApproved(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);

    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    // 상태 전이에 실패하면 마지막 flush를 실행하지 않는다.
    verify(repository, never()).flush();

    // 실제 DB 롤백 여부는 통합 테스트에서 검증한다.
  }

  @Test
  @DisplayName("DB 버전 충돌은 상태 충돌 오류로 변환한다")
  void optimisticLockFailure() {

    Report report = createSubmittedReport();

    mockReview(report);

    doThrow(new OptimisticLockingFailureException("Report version conflict"))
        .when(repository)
        .flush();

    assertApproveError(ReportErrorCode.STATE_CONFLICT);
  }

  @Test
  @DisplayName("업무 배정 잠금 후 보고서를 잠그고 상태를 변경한다")
  void reviewExecutionOrder() {

    Report report = createSubmittedReport();

    mockReview(report);
    mockVersionUpdate(report);

    service.approve(REPORT_ID, new ReportApproveRequest(VERSION));

    InOrder order = inOrder(reviewAccess, repository, notificationCreationService);

    // 인증된 검토자의 정보를 확인한다.
    order.verify(reviewAccess).requireReviewer();

    // 보고서가 소속된 업무 배정 ID를 조회한다.
    order.verify(repository).findAssignmentId(TENANT_ID, REPORT_ID);

    // Task → Assignment 잠금을 획득한다.
    order.verify(reviewAccess).lockForReview(CONTEXT, ASSIGNMENT_ID);

    // 최신 Report 잠금을 획득한다.
    order
        .verify(repository)
        .findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(TENANT_ID, ASSIGNMENT_ID);

    // 업무 배정의 상태를 승인으로 변경한다.
    order.verify(reviewAccess).markApproved(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);

    // 변경된 데이터를 DB에 반영한다.
    order.verify(repository).flush();
    order
        .verify(notificationCreationService)
        .notifyReportReviewed(
            TENANT_ID,
            SUBMITTER_ID,
            ASSIGNMENT_ID,
            REPORT_ID,
            NotificationEventType.REPORT_APPROVED);
  }

  @Test
  void invalidReviewerTenantIsRejected() {

    when(reviewAccess.requireReviewer()).thenReturn(new ReviewContext(0L, REVIEWER_ID));

    assertApproveError(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(repository);
  }

  @Test
  void invalidReviewerUserIsRejected() {

    when(reviewAccess.requireReviewer()).thenReturn(new ReviewContext(TENANT_ID, null));

    assertApproveError(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(repository);
  }

  @Test
  void lockedCrossTenantReportIsRejected() {

    Report report = createSubmittedReport();
    ReflectionTestUtils.setField(report, "tenantId", 999L);
    mockReview(report);

    assertApproveError(ReportErrorCode.NOT_FOUND);

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());
    assertNull(report.getReviewedBy());
    verifyNoStateTransition();
  }

  @Test
  void lockedReportAssignmentMismatchIsRejected() {

    Report report = createSubmittedReport();
    ReflectionTestUtils.setField(report, "assignmentId", 999L);
    mockReview(report);

    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());
    verifyNoStateTransition();
  }

  @Test
  void missingLatestReportAfterAssignmentLockIsRejected() {

    mockReview(createSubmittedReport());

    when(repository.findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
            TENANT_ID, ASSIGNMENT_ID))
        .thenReturn(Optional.empty());

    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    verify(reviewAccess).lockForReview(CONTEXT, ASSIGNMENT_ID);
    verifyNoStateTransition();
  }

  @Test
  void nullAssignmentReviewStateIsRejected() {

    mockReview(createSubmittedReport());

    when(reviewAccess.lockForReview(CONTEXT, ASSIGNMENT_ID))
        .thenReturn(null, new LockedReview(null, ASSIGNMENT_VERSION));

    assertApproveError(ReportErrorCode.STATE_CONFLICT);
    assertApproveError(ReportErrorCode.STATE_CONFLICT);

    verify(repository, never())
        .findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(anyLong(), anyLong());

    verifyNoStateTransition();
  }

  @Test
  void selfRejectionIsForbidden() {

    Report report = createSubmittedReport();
    ReflectionTestUtils.setField(report, "submittedBy", REVIEWER_ID);
    mockReview(report);

    assertRejectError(ReportErrorCode.FORBIDDEN);

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());
    assertNull(report.getRejectionReason());
    verifyNoStateTransition();
  }

  @Test
  void rejectionPermissionFailurePrecedesVersionConflict() {

    Report report = createSubmittedReport();
    ReflectionTestUtils.setField(report, "version", 99L);
    mockReview(report);

    when(reviewAccess.lockForReview(CONTEXT, ASSIGNMENT_ID))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    assertRejectError(ReportErrorCode.FORBIDDEN);

    verify(repository, never())
        .findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(anyLong(), anyLong());

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());
    verifyNoStateTransition();
  }

  @Test
  void rejectionTransitionFailureIsPropagated() {

    Report report = createSubmittedReport();
    mockReview(report);

    BusinessException failure = new BusinessException(ReportErrorCode.FORBIDDEN);

    doThrow(failure).when(reviewAccess).markRejected(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> service.reject(REPORT_ID, new ReportRejectRequest(REJECTION_REASON, VERSION)));

    assertSame(failure, exception);

    verify(reviewAccess).markRejected(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);
    verify(reviewAccess, never()).markApproved(any(), anyLong(), anyLong());
    verify(repository, never()).flush();
  }

  @Test
  void rejectionOptimisticLockFailureIsMapped() {

    mockReview(createSubmittedReport());

    doThrow(new OptimisticLockingFailureException("Report version conflict"))
        .when(repository)
        .flush();

    assertRejectError(ReportErrorCode.STATE_CONFLICT);

    verify(reviewAccess).markRejected(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);
    verify(repository).flush();
  }

  @Test
  void rejectionPreservesLockAndTransitionOrder() {

    Report report = createSubmittedReport();

    mockReview(report);
    mockVersionUpdate(report);

    service.reject(REPORT_ID, new ReportRejectRequest(REJECTION_REASON, VERSION));

    InOrder order = inOrder(reviewAccess, repository, notificationCreationService);

    order.verify(reviewAccess).requireReviewer();
    order.verify(repository).findAssignmentId(TENANT_ID, REPORT_ID);
    order.verify(reviewAccess).lockForReview(CONTEXT, ASSIGNMENT_ID);

    order
        .verify(repository)
        .findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(TENANT_ID, ASSIGNMENT_ID);

    order.verify(reviewAccess).markRejected(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);
    order.verify(repository).flush();
    order
        .verify(notificationCreationService)
        .notifyReportReviewed(
            TENANT_ID,
            SUBMITTER_ID,
            ASSIGNMENT_ID,
            REPORT_ID,
            NotificationEventType.REPORT_REJECTED);

    verify(reviewAccess, never()).markApproved(any(), anyLong(), anyLong());
  }

  @Test
  void largeReportVersionIsComparedByValue() {

    Report report = createSubmittedReport();

    ReflectionTestUtils.setField(report, "version", 1000L);

    mockReview(report);

    doAnswer(
            invocation -> {
              ReflectionTestUtils.setField(report, "version", 1001L);
              return null;
            })
        .when(repository)
        .flush();

    ReviewResponse response = service.approve(REPORT_ID, new ReportApproveRequest(1000L));

    assertEquals(ReportStatus.APPROVED, response.status());
    assertEquals(1001L, response.version());

    verify(reviewAccess).markApproved(CONTEXT, ASSIGNMENT_ID, ASSIGNMENT_VERSION);
  }

  private void assertRejectError(ReportErrorCode expectedError) {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> service.reject(REPORT_ID, new ReportRejectRequest(REJECTION_REASON, VERSION)));

    assertEquals(expectedError, exception.getErrorCode());
    verifyNoInteractions(notificationCreationService);
  }

  /** 테스트용 검토 대기 보고서를 생성한다. */
  private Report createSubmittedReport() {

    Report report =
        Report.create(TENANT_ID, ASSIGNMENT_ID, 1, SUBMITTER_ID, "업무 완료 보고", NOW_UTC.minusHours(1));

    // 실제 DB에서 발급되는 ID와 버전을 설정한다.
    ReflectionTestUtils.setField(report, "id", REPORT_ID);

    ReflectionTestUtils.setField(report, "version", VERSION);

    return report;
  }

  /** 정상적인 인증 및 업무 배정 잠금 동작을 재현한다. */
  private void mockReview(Report report) {

    when(reviewAccess.requireReviewer()).thenReturn(CONTEXT);

    when(repository.findAssignmentId(TENANT_ID, REPORT_ID)).thenReturn(Optional.of(ASSIGNMENT_ID));

    when(reviewAccess.lockForReview(CONTEXT, ASSIGNMENT_ID))
        .thenReturn(new LockedReview(AssignmentReviewState.IN_REVIEW, ASSIGNMENT_VERSION));

    when(repository.findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
            TENANT_ID, ASSIGNMENT_ID))
        .thenReturn(Optional.of(report));
  }

  /** JPA flush 이후 버전이 증가하는 동작을 재현한다. */
  private void mockVersionUpdate(Report report) {

    doAnswer(
            invocation -> {
              ReflectionTestUtils.setField(report, "version", 1L);

              return null;
            })
        .when(repository)
        .flush();
  }

  /** 승인 요청 실패 시 예상한 오류 코드를 검사한다. */
  private void assertApproveError(ReportErrorCode expectedError) {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> service.approve(REPORT_ID, new ReportApproveRequest(VERSION)));

    assertEquals(expectedError, exception.getErrorCode());
    verifyNoInteractions(notificationCreationService);
  }

  /** 검증 실패 시 업무 배정 상태가 변경되지 않았는지 확인한다. */
  private void verifyNoStateTransition() {

    verify(reviewAccess, never()).markApproved(any(ReviewContext.class), anyLong(), anyLong());

    verify(reviewAccess, never()).markRejected(any(ReviewContext.class), anyLong(), anyLong());

    verify(repository, never()).flush();
    verifyNoInteractions(notificationCreationService);
  }
}
