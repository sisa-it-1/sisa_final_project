package com.sisa.domain.report.service;

/** 첨부파일 삭제에 필요한 인증 및 업무 배정 접근 계약. */
public interface AttachmentDeleteAccess {

  /**
   * 현재 인증된 사용자의 회사 및 사용자 정보를 반환한다.
   *
   * <p>TENANT 인증 범위와 유효한 회사 소속을 검사해야 한다.
   */
  DeleteContext requireDeleter();

  /**
   * 업무 및 배정을 잠그고 첨부파일 삭제 권한을 검사한다.
   *
   * <p>Task → Assignment 순서로 잠금을 획득한다. 현재 인증 정보와 회사 및 지점 접근 권한을 재확인한다.
   */
  void lockForDelete(DeleteContext context, Long assignmentId);

  /** 인증된 첨부파일 삭제 사용자 정보. */
  record DeleteContext(

      // 현재 인증된 회사 ID
      Long tenantId,

      // 현재 인증된 사용자 ID
      Long userId) {}
}
