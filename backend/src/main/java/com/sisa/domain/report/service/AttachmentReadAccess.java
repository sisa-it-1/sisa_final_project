package com.sisa.domain.report.service;

/** 첨부파일 조회에 필요한 인증 및 접근 권한 계약. */
public interface AttachmentReadAccess {

  /**
   * 현재 인증된 사용자의 회사 및 사용자 정보를 반환한다.
   *
   * <p>TENANT 인증 범위와 유효한 회사 소속 여부를 검사해야 한다.
   */
  ReadContext requireReader();

  /**
   * 임시 첨부파일이 소속된 업무 배정의 접근 권한을 검사한다.
   *
   * <p>현재 회사 및 지점의 접근 권한을 확인해야 한다.
   */
  void requireStagedReadAllowed(ReadContext context, Long assignmentId);

  /**
   * 보고서에 연결된 첨부파일의 조회 권한을 검사한다.
   *
   * <p>업무 배정과 보고서의 관계 및 보고서 조회 권한을 확인한다.
   */
  void requireReportReadAllowed(ReadContext context, Long assignmentId, Long reportId);

  /** 인증된 첨부파일 조회 사용자 정보. */
  record ReadContext(

      // 현재 인증된 회사 ID
      Long tenantId,

      // 현재 인증된 사용자 ID
      Long userId) {}
}
