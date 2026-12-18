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
import com.sisa.domain.report.service.ReportReviewAccess.LockedReview;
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

    // 승인 요청 데이터가 존재하는지 확인한다.
    if (request == null) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    // 보고서 ID 및 요청 버전을 검사한다.
    validateRequest(reportId, request.version());

    // 공통 검토 기능을 실행한다.
    return review(reportId, request.version(), ReportStatus.APPROVED, null);
  }

  /** 제출된 업무 보고서를 반려한다. (RPT-API-09) */
  @Transactional
  public ReviewResponse reject(Long reportId, ReportRejectRequest request) {

    // 반려 요청 데이터가 존재하는지 확인한다.
    if (request == null) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    // 보고서 ID 및 요청 버전을 검사한다.
    validateRequest(reportId, request.version());

    // 반려 사유의 유효성을 검사한다.
    validateRejectionReason(request.reason());

    // 공통 검토 기능을 실행한다.
    return review(reportId, request.version(), ReportStatus.REJECTED, request.reason());
  }

  /** 승인 및 반려의 공통 처리 로직. */
  private ReviewResponse review(
      Long reportId, Long version, ReportStatus targetStatus, String rejectionReason) {

    // 현재 인증된 검토자 정보를 가져온다.
    ReviewContext context = reviewAccess.requireReviewer();

    validateContext(context);

    // 현재 회사에 소속된 보고서의 업무 배정 ID를 조회한다.
    Long assignmentId =
        reportRepository
            .findAssignmentId(context.tenantId(), reportId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    // Task → Assignment 순서로 잠금을 획득한다.
    // 동시에 현재 사용자의 검토 권한을 확인한다.
    LockedReview lockedReview = reviewAccess.lockForReview(context, assignmentId);

    // 업무 배정이 검토 대기 상태여야 한다.
    if (lockedReview == null || lockedReview.state() != AssignmentReviewState.IN_REVIEW) {

      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    // 해당 업무의 최신 보고서를 조회하고 쓰기 잠금을 획득한다.
    Report report =
        reportRepository
            .findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
                context.tenantId(), assignmentId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.STATE_CONFLICT));

    // 보고서의 회사, 업무 배정 및 상태를 검사한다.
    validateReport(report, context, assignmentId, reportId, version);

    // 모든 잠금 획득 이후 현재 UTC 시각을 계산한다.
    LocalDateTime now =
        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

    try {

      // 기존 Report 엔티티의 상태 변경 기능을 사용한다.
      if (targetStatus == ReportStatus.APPROVED) {

        // 보고서를 승인 상태로 변경한다.
        report.approve(context.userId(), now);

        // 해당 업무 배정도 승인 상태로 변경한다.
        reviewAccess.markApproved(context, assignmentId, lockedReview.version());

      } else if (targetStatus == ReportStatus.REJECTED) {

        // 보고서를 반려하고 반려 사유를 저장한다.
        report.reject(context.userId(), now, rejectionReason);

        // 해당 업무 배정도 반려 상태로 변경한다.
        reviewAccess.markRejected(context, assignmentId, lockedReview.version());

      } else {

        throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
      }

      // 변경된 보고서와 업무 배정 정보를 DB에 반영한다.
      // JPA의 @Version 값도 flush 과정에서 갱신된다.
      reportRepository.flush();

    } catch (OptimisticLockingFailureException e) {

      // 다른 트랜잭션에서 먼저 상태를 변경한 경우
      // 상태 충돌 오류로 변환한다.
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    // 상태 변경이 DB에 반영된 뒤 보고서 제출자에게 검토 결과를 알린다.
    NotificationEventType eventType =
        targetStatus == ReportStatus.APPROVED
            ? NotificationEventType.REPORT_APPROVED
            : NotificationEventType.REPORT_REJECTED;

    notificationCreationService.notifyReportReviewed(
        context.tenantId(), report.getSubmittedBy(), assignmentId, report.getId(), eventType);

    // 승인 또는 반려 결과를 응답 DTO로 변환한다.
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

    // 다른 회사의 보고서는 처리할 수 없다.
    if (!Objects.equals(report.getTenantId(), context.tenantId())) {

      throw new BusinessException(ReportErrorCode.NOT_FOUND);
    }

    // 현재 업무 배정과 보고서의 배정 정보가 일치해야 한다.
    if (!Objects.equals(report.getAssignmentId(), assignmentId)) {

      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    // 본인이 작성한 보고서는 직접 검토할 수 없다.
    // 자기 보고 검토 허용 여부가 확정되기 전까지 적용할 임시 정책이다.
    if (Objects.equals(report.getSubmittedBy(), context.userId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    // 가장 최근 회차의 보고서만 승인하거나 반려할 수 있다.
    if (!Objects.equals(report.getId(), reportId)) {

      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    // 이미 승인되거나 반려된 보고서는 다시 처리할 수 없다.
    if (!report.isSubmitted()) {

      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    // 사용자가 조회한 버전과 현재 DB 버전이 일치해야 한다.
    if (!Objects.equals(report.getVersion(), version)) {

      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }
  }
}
