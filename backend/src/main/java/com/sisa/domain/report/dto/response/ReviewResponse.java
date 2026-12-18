package com.sisa.domain.report.dto.response;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportStatus;
import java.time.Instant;
import java.time.ZoneOffset;

/** 업무 보고서 승인 및 반려 응답 DTO (RPT-API-08~09). */
public record ReviewResponse(

    // 보고서 고유 ID
    String id,

    // 승인 또는 반려 처리된 보고서 상태
    ReportStatus status,

    // 변경된 업무 배정 상태
    String assignmentStatus,

    // 보고서를 검토한 사용자 ID
    String reviewedBy,

    // 보고서 검토 완료 시각 (UTC)
    Instant reviewedAt,

    // 변경된 보고서 버전
    Long version,

    // 보고서 반려 사유
    // 승인된 경우에는 null을 반환한다.
    String rejectionReason) {

  /** 검토가 완료된 보고서 엔티티를 응답 DTO로 변환한다. */
  public static ReviewResponse from(Report report, String assignmentStatus) {

    return new ReviewResponse(

        // 기존 API 설계에 따라 ID는 문자열로 반환한다.
        report.getId().toString(),
        report.getStatus(),
        assignmentStatus,
        report.getReviewedBy().toString(),

        // DB에 저장된 UTC 시각을 Instant로 변환한다.
        report.getReviewedAt().toInstant(ZoneOffset.UTC),
        report.getVersion(),
        report.getRejectionReason());
  }
}
