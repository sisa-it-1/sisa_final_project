package com.sisa.domain.report.dto.response;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportStatus;
import java.time.Instant;
import java.time.ZoneOffset;

/** 업무 보고서 제출 및 재제출 응답 DTO (RPT-API-04). */
public record ReportSubmitResponse(

    // 생성된 보고서 ID
    String id,

    // 보고 대상 업무 배정 ID
    String assignmentId,

    // 보고서 제출 회차
    int revisionNo,

    // 보고서 현재 상태
    ReportStatus status,

    // 업무 배정의 현재 상태
    String assignmentStatus,

    // 보고서의 낙관적 잠금 버전
    Long version,

    // 보고서 제출 시각 (UTC)
    Instant submittedAt) {

  /** 저장된 보고서 엔티티를 API 응답 DTO로 변환한다. */
  public static ReportSubmitResponse from(Report report, String assignmentStatus) {

    return new ReportSubmitResponse(
        report.getId().toString(),
        report.getAssignmentId().toString(),
        report.getRevisionNo(),
        report.getStatus(),
        assignmentStatus,
        report.getVersion(),
        report.getSubmittedAt().toInstant(ZoneOffset.UTC));
  }
}
