package com.sisa.domain.report.entity;

/** 업무 보고서의 처리 상태를 정의한다. */
public enum ReportStatus {

  // 보고서 제출 완료 및 관리자 검토 대기
  SUBMITTED,

  // 관리자가 보고서를 승인한 상태
  APPROVED,

  // 관리자가 보고서를 반려한 상태
  REJECTED
}
