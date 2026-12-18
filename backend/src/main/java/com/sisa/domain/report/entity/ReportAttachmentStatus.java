package com.sisa.domain.report.entity;

/** 업무 보고서 첨부파일의 상태를 정의한다. */
public enum ReportAttachmentStatus {

  // 파일이 업로드되었지만 보고서에 연결되지 않은 상태
  STAGED,

  // 파일이 제출된 보고서에 연결된 상태
  ATTACHED
}
