package com.sisa.domain.report.service;

import java.util.List;

/** 업무 보고서 조회에 필요한 인증 및 업무 배정 연동 계약. */
public interface ReportQueryAccess {

  enum HistoryReadScope {
    OWN_ONLY,
    ALL
  }

  /**
   * 현재 인증된 조회 사용자의 정보를 반환한다.
   *
   * <p>TENANT 인증 범위 및 유효한 회사 소속을 검사한다.
   */
  QueryContext requireReader();

  /**
   * 특정 업무 배정의 보고 이력 조회 권한을 검사한다.
   *
   * <p>RPT-API-05: 업무 보고 이력 조회. 현재 회사와 지점 및 업무 배정에 대한 접근 권한을 확인한다.
   */
  HistoryReadScope requireHistoryReadAllowed(QueryContext context, Long assignmentId);

  /**
   * 특정 보고서의 상세 조회 권한을 검사한다.
   *
   * <p>RPT-API-06: 업무 보고 상세 조회. 업무 배정과 보고서의 관계 및 현재 사용자의 조회 권한을 확인한다.
   */
  void requireReportReadAllowed(QueryContext context, Long assignmentId, Long reportId);

  /**
   * 현재 사용자가 검토할 수 있는 업무 배정 ID 목록을 반환한다.
   *
   * <p>RPT-API-07: 승인 대기 목록 조회. 검토 권한 및 현재 회사와 지점의 접근 범위를 확인한다. IN_REVIEW 상태인 업무 배정만 반환한다.
   * branchId가 null이면 검토 가능한 전체 지점을 대상으로 한다. 검토 권한 자체가 없으면 접근을 거부한다. 검토 가능한 업무 배정이 없으면 빈 목록을 반환한다.
   */
  List<Long> findReviewableAssignmentIds(QueryContext context, Long branchId);

  /** 현재 인증된 보고서 조회 사용자의 정보. */
  record QueryContext(

      // 현재 인증된 회사 ID
      Long tenantId,

      // 현재 인증된 사용자 ID
      Long userId) {}
}
