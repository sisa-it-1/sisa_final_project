package com.sisa.domain.report.service;

/** 만료된 첨부파일 정리에 필요한 업무 배정 잠금 계약. */
public interface AttachmentCleanupAccess {

  /**
   * 시스템 내부의 만료 파일 정리를 위해 업무와 배정을 잠근다.
   *
   * <p>Task → Assignment 순서로 잠금을 획득한다. 회사 ID와 업무 배정 ID의 관계를 반드시 확인한다. 호출자의 DB 트랜잭션에 참여해야 한다.
   *
   * <p>사용자 인증을 우회하는 공개 API로 사용하면 안 된다.
   */
  void lockForCleanup(Long tenantId, Long assignmentId);
}
