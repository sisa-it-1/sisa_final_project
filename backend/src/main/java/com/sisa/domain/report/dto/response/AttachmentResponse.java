package com.sisa.domain.report.dto.response;

import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportAttachmentStatus;
import java.time.Instant;
import java.time.ZoneOffset;

/** 업무 보고서 사진 업로드 응답 DTO (RPT-API-01). */
public record AttachmentResponse(

    // 첨부파일 고유 ID
    String id,

    // 업무 배정 ID
    String assignmentId,

    // 첨부파일의 현재 상태
    ReportAttachmentStatus status,

    // 사용자가 업로드한 원본 파일명
    String originalName,

    // 파일의 MIME 타입
    String contentType,

    // 파일 크기 (바이트 단위)
    long sizeBytes,

    // 임시 첨부파일의 만료 시각 (UTC)
    Instant expiresAt) {

  /** 첨부파일 엔티티를 API 응답 DTO로 변환한다. */
  public static AttachmentResponse from(ReportAttachment attachment) {

    return new AttachmentResponse(

        // 기존 API 설계에 따라 ID는 문자열로 반환한다.
        attachment.getId().toString(),
        attachment.getAssignmentId().toString(),
        attachment.getStatus(),
        attachment.getOriginalName(),
        attachment.getContentType(),
        attachment.getSizeBytes(),

        // ATTACHED 상태의 첨부파일은 만료 시간이 존재하지 않는다.
        attachment.getExpiresAt() == null
            ? null
            : attachment.getExpiresAt().toInstant(ZoneOffset.UTC));
  }
}
