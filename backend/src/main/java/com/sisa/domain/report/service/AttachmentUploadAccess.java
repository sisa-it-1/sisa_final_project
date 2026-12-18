package com.sisa.domain.report.service;

/** 사진 업로드에 필요한 인증 및 업무 배정 접근 계약. */
public interface AttachmentUploadAccess {

  /**
   * 파일을 저장하기 전에 사용자의 업로드 권한을 검사한다.
   *
   * <p>현재 회사의 유효한 소속인지 확인하고, 해당 업무 배정에 사진을 첨부할 수 있는지 검사한다.
   */
  UploadContext requireUploadAllowed(Long assignmentId);

  /**
   * DB 트랜잭션 내부에서 업무 및 배정을 잠그고 업로드 권한과 업무 상태를 다시 검사한다.
   *
   * <p>잠금 순서는 Task → Assignment 순서를 따른다.
   */
  UploadContext lockForUpload(Long assignmentId);

  /** 인증 및 권한 검사가 완료된 업로드 컨텍스트. */
  record UploadContext(

      // 현재 인증된 사용자의 회사 ID
      Long tenantId,

      // 현재 인증된 사용자 ID
      Long userId,

      // 사진을 첨부할 업무 배정 ID
      Long assignmentId) {}
}
