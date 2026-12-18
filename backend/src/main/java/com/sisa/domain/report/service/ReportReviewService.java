package com.sisa.domain.report.service;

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
import com.sisa.domain.report.service.ReportReviewAccess.ReviewContext;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.annotation.Transactional;

/** 업무 보고서의 승인 및 반려를 처리하는 Service. */
@RequiredArgsConstructor
public class ReportReviewService {

  private final ReportRepository reportRepository;
  private final ReportReviewAccess reviewAccess;
  private final Clock clock;
  private final NotificationCreationService notificationCreationService;

  /** 제출된 업무 보고서를 승인한다. (RPT-API-08) */
  @Transactional
  public ReviewResponse approve(Long reportId, ReportApproveRequest request) {

    if (request == null) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    validateRequest(reportId, request.version());

    return review(reportId, request.version(), ReportStatus.APPROVED, null);
  }

  /** 제출된 업무 보고서를 반려한다. (RPT-API-09) */
  @Transactional
  public ReviewResponse reject(Long reportId, ReportRejectRequest request) {

    if (request == null) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    validateRequest(reportId, request.version());

    validateRejectionReason(request.reason());

    return review(reportId, request.version(), ReportStatus.REJECTED, request.reason());
  }

  /** 승인 및 반려의 공통 처리 로직. */
  private ReviewResponse review(
      Long reportId, Long version, ReportStatus targetStatus, String rejectionReason) {

    ReviewContext context = reviewAccess.requireReviewer();

    validateContext(context);

    Long assignmentId =
        reportRepository
            .findAssignmentId(context.tenantId(), reportId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    AssignmentReviewState assignmentState = reviewAccess.lockForReview(context, assignmentId);

    if (assignmentState != AssignmentReviewState.IN_REVIEW) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    Report report =
        reportRepository
            .findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
                context.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.STATE_CONFLICT));

    validateReport(report, context, assignmentId, reportId, version);

    LocalDateTime now =
        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

    try {
      if (targetStatus == ReportStatus.APPROVED) {

        report.approve(context.userId(), now);

        reviewAccess.markApproved(context, assignmentId);

      } else if (targetStatus == ReportStatus.REJECTED) {

        report.reject(context.userId(), now, rejectionReason);

        reviewAccess.markRejected(context, assignmentId);

      } else {

        throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
      }

      reportRepository.flush();

    } catch (OptimisticLockingFailureException e) {

      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    NotificationEventType eventType =
        targetStatus == ReportStatus.APPROVED
            ? NotificationEventType.REPORT_APPROVED
            : NotificationEventType.REPORT_REJECTED;

    notificationCreationService.notifyReportReviewed(
        report.getTenantId(), report.getSubmittedBy(), assignmentId, report.getId(), eventType);

    return ReviewResponse.from(report, targetStatus.name());
  }

  /** 보고서 ID 및 요청 버전의 유효성을 검사한다. */
  private void validateRequest(Long reportId, Long version) {

    if (reportId == null || reportId <= 0 || version == null || version < 0) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
  }

  /** 반려 사유의 필수 입력 여부와 최대 길이를 검사한다. */
  private void validateRejectionReason(String reason) {

    if (reason == null || reason.isBlank() || reason.length() > 1000) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
  }

  /** 인증된 검토자 정보의 기본 유효성을 검사한다. */
  private void validateContext(ReviewContext context) {

    if (context == null
        || context.tenantId() == null
        || context.tenantId() <= 0
        || context.userId() == null
        || context.userId() <= 0) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }
  }

  /** 검토 대상 보고서의 권한, 상태 및 버전을 검사한다. */
  private void validateReport(
      Report report, ReviewContext context, Long assignmentId, Long reportId, Long version) {

    if (!Objects.equals(report.getTenantId(), context.tenantId())) {
      throw new BusinessException(ReportErrorCode.NOT_FOUND);
    }

    if (!Objects.equals(report.getAssignmentId(), assignmentId)) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    if (Objects.equals(report.getSubmittedBy(), context.userId())) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    if (!Objects.equals(report.getId(), reportId)) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    if (!report.isSubmitted()) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    if (!Objects.equals(report.getVersion(), version)) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }
  }
}
