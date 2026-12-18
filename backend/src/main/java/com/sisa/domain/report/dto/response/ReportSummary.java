package com.sisa.domain.report.dto.response;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportStatus;
import java.time.Instant;
import java.time.ZoneOffset;

/**
 * 업무 보고서 목록 조회에 사용되는 요약 응답 DTO.
 *
 * <p>RPT-API-05: 업무 보고 이력 조회 RPT-API-07: 승인 대기 목록 조회
 */
public record ReportSummary(

    // 보고서 고유 ID
    String id,

    // 보고 대상 업무 배정 ID
    String assignmentId,

    // 보고서 제출 회차
    int revisionNo,

    // 현재 보고서 상태
    ReportStatus status,

    // 보고서를 제출한 사용자 ID
    String submittedBy,

    // 보고서 제출 시각 (UTC)
    Instant submittedAt,

    // 동시 수정 충돌을 방지하기 위한 버전
    Long version) {

  /** 보고서 엔티티를 목록 조회용 응답 DTO로 변환한다. */
  public static ReportSummary from(Report report) {

    return new ReportSummary(

        // API 설계에 따라 ID는 문자열로 변환한다.
        report.getId().toString(),
        report.getAssignmentId().toString(),
        report.getRevisionNo(),
        report.getStatus(),
        report.getSubmittedBy().toString(),

        // DB의 UTC 시각을 Instant로 변환한다.
        report.getSubmittedAt().toInstant(ZoneOffset.UTC),
        report.getVersion());
  }
}
