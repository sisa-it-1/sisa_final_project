package com.sisa.domain.report.dto.response;

import com.sisa.domain.report.entity.ReportAttachment;

/** 업무 보고서 상세 조회에 사용되는 첨부파일 응답 DTO (RPT-API-06). */
public record ReportAttachmentResponse(

    // 첨부파일 고유 ID
    String id,

    // 사용자가 업로드한 원본 파일명
    String originalName,

    // 첨부파일의 MIME 타입
    String contentType,

    // 첨부파일 크기 (바이트 단위)
    long sizeBytes,

    // 첨부파일의 실제 내용을 조회할 수 있는 API 주소
    String contentUrl) {

  /** 첨부파일 엔티티를 상세 조회용 응답 DTO로 변환한다. */
  public static ReportAttachmentResponse from(ReportAttachment attachment) {

    return new ReportAttachmentResponse(

        // API 설계에 따라 ID는 문자열로 반환한다.
        attachment.getId().toString(),
        attachment.getOriginalName(),
        attachment.getContentType(),
        attachment.getSizeBytes(),

        // 실제 저장 경로 대신 첨부파일 조회 API 주소를 반환한다.
        "/api/attachments/" + attachment.getId() + "/content");
  }
}
