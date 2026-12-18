package com.sisa.domain.report.service;

/** 보고서 제출에 필요한 인증 및 업무 배정 연동 계약. */
public interface ReportSubmissionAccess {

  /**
   * 현재 로그인 사용자와 소속 및 업무 배정 접근 권한을 확인한다.
   *
   * <p>실제 구현에서는 Task와 Assignment 잠금을 순서대로 획득하고, 배포된 업무의 수행 권한과 제출 가능한 상태를 확인해야 한다.
   */
  SubmissionContext lockForSubmission(Long assignmentId);

  /** 잠금 및 버전 검증을 유지하면서 업무 배정 상태를 IN_REVIEW로 변경한다. */
  void markInReview(SubmissionContext context);

  /** 보고서를 제출할 수 있는 업무 배정 상태. */
  enum SubmissionState {
    ASSIGNED,
    REJECTED
  }

  /** 인증 정보와 잠금 조회 결과를 전달하는 내부 객체. */
  record SubmissionContext(
      Long tenantId, Long userId, Long assignmentId, long version, SubmissionState state) {}
}
