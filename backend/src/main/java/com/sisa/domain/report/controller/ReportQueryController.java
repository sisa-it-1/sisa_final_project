package com.sisa.domain.report.controller;

import com.sisa.domain.report.dto.response.ReportDetailResponse;
import com.sisa.domain.report.dto.response.ReportPageResponse;
import com.sisa.domain.report.dto.response.ReportSummary;
import com.sisa.domain.report.service.ReportQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 업무 보고서의 조회 API를 제공하는 Controller. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.report.query", name = "enabled", havingValue = "true")
public class ReportQueryController {

  private final ReportQueryService reportQueryService;

  /**
   * 특정 업무 배정의 보고 이력을 조회한다.
   *
   * <p>RPT-API-05: 업무 보고 이력 조회.
   */
  @GetMapping("/assignments/{assignmentId}/reports")
  public ReportPageResponse<ReportSummary> getHistory(
      @PathVariable("assignmentId") Long assignmentId,
      @RequestParam(value = "page", required = false) Integer page,
      @RequestParam(value = "size", required = false) Integer size) {

    // 페이지 기본값과 조회 권한은 Service에서 검사한다.
    return reportQueryService.getHistory(assignmentId, page, size);
  }

  /**
   * 특정 보고서의 상세 정보를 조회한다.
   *
   * <p>RPT-API-06: 업무 보고 상세 조회.
   */
  @GetMapping("/reports/{reportId}")
  public ReportDetailResponse getDetail(@PathVariable("reportId") Long reportId) {

    // 보고서 본문과 첨부파일 정보를 반환한다.
    return reportQueryService.getDetail(reportId);
  }

  /**
   * 현재 사용자의 승인 대기 보고서 목록을 조회한다.
   *
   * <p>RPT-API-07: 승인 대기 목록 조회.
   */
  @GetMapping("/reports/review-queue")
  public ReportPageResponse<ReportSummary> getReviewQueue(
      @RequestParam(value = "branchId", required = false) Long branchId,
      @RequestParam(value = "page", required = false) Integer page,
      @RequestParam(value = "size", required = false) Integer size) {

    // 현재 사용자가 검토할 수 있는 보고서만 반환한다.
    return reportQueryService.getReviewQueue(branchId, page, size);
  }
}
