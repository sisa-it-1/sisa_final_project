package com.sisa.domain.report.service;

/** 업무 보고서 승인 및 반려에 필요한 인증과 업무 배정 연동 계약. */
public interface ReportReviewAccess {

  /**
   * 현재 인증된 검토자의 정보를 반환한다.
   *
   * <p>TENANT 인증 범위 및 유효한 회사 소속을 검사한다.
   */
  ReviewContext requireReviewer();

  /**
   * 업무와 배정을 잠그고 현재 사용자의 검토 권한을 검사한다.
   *
   * <p>Task → Assignment 순서로 잠금을 획득한다. 현재 회사 및 지점에 대한 검토 권한을 확인한다. 잠금 획득 이후의 업무 배정 상태를 반환한다.
   */
  LockedReview lockForReview(ReviewContext context, Long assignmentId);

  /**
   * 검토 대기 상태의 업무 배정을 승인 상태로 변경한다.
   *
   * <p>기존 보고서 트랜잭션에 참여해야 한다.
   */
  void markApproved(ReviewContext context, Long assignmentId, long assignmentVersion);

  /**
   * 검토 대기 상태의 업무 배정을 반려 상태로 변경한다.
   *
   * <p>기존 보고서 트랜잭션에 참여해야 한다.
   */
  void markRejected(ReviewContext context, Long assignmentId, long assignmentVersion);

  /** 현재 인증된 보고서 검토자의 정보. */
  record ReviewContext(

      // 현재 인증된 회사 ID
      Long tenantId,

      // 현재 인증된 검토자 ID
      Long userId) {}

  /** 보고서 검토 시 확인할 업무 배정 상태. */
  record LockedReview(AssignmentReviewState state, long version) {}

  enum AssignmentReviewState {
    ASSIGNED,
    IN_REVIEW,
    APPROVED,
    REJECTED,
    CANCELLED
  }
}
