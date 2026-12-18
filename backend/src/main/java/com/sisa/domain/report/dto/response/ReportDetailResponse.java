package com.sisa.domain.report.dto.response;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportStatus;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

/** 업무 보고서 상세 조회 응답 DTO (RPT-API-06). */
public record ReportDetailResponse(

    // 보고서 고유 ID
    String id,

    // 보고 대상 업무 배정 ID
    String assignmentId,

    // 보고서 제출 회차
    int revisionNo,

    // 업무 수행 결과 및 메모
    String memo,

    // 현재 보고서 상태
    ReportStatus status,

    // 보고서를 제출한 사용자 ID
    String submittedBy,

    // 보고서 제출 시각 (UTC)
    Instant submittedAt,

    // 보고서를 승인 또는 반려한 사용자 ID
    String reviewedBy,

    // 보고서 검토 완료 시각 (UTC)
    Instant reviewedAt,

    // 보고서 반려 사유
    String rejectionReason,

    // 동시 수정 충돌을 방지하기 위한 버전
    Long version,

    // 보고서에 연결된 첨부파일 목록
    List<ReportAttachmentResponse> attachments) {

  /** 보고서 엔티티와 첨부파일 목록을 상세 조회 DTO로 변환한다. */
  public static ReportDetailResponse from(Report report, List<ReportAttachment> attachments) {

    return new ReportDetailResponse(

        // API 설계에 따라 ID는 문자열로 반환한다.
        report.getId().toString(),
        report.getAssignmentId().toString(),
        report.getRevisionNo(),
        report.getMemo(),
        report.getStatus(),
        report.getSubmittedBy().toString(),

        // DB에 저장된 UTC 시각을 Instant로 변환한다.
        report.getSubmittedAt().toInstant(ZoneOffset.UTC),

        // 아직 검토하지 않은 보고서는 검토자가 존재하지 않는다.
        report.getReviewedBy() == null ? null : report.getReviewedBy().toString(),

        // 아직 검토하지 않은 보고서는 검토 시각도 존재하지 않는다.
        report.getReviewedAt() == null ? null : report.getReviewedAt().toInstant(ZoneOffset.UTC),
        report.getRejectionReason(),
        report.getVersion(),

        // 첨부파일 엔티티 목록을 응답 DTO 목록으로 변환한다.
        attachments.stream().map(ReportAttachmentResponse::from).toList());
  }
}
