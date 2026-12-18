package com.sisa.domain.report.controller;

import com.sisa.domain.report.dto.request.ReportApproveRequest;
import com.sisa.domain.report.dto.request.ReportRejectRequest;
import com.sisa.domain.report.dto.response.ReviewResponse;
import com.sisa.domain.report.service.ReportReviewService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 업무 보고서의 승인 및 반려 API를 제공하는 Controller. */
@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.report.review", name = "enabled", havingValue = "true")
public class ReportReviewController {

  private final ReportReviewService reportReviewService;

  /**
   * 제출된 업무 보고서를 승인한다.
   *
   * <p>RPT-API-08: 업무 보고서 승인.
   */
  @PostMapping("/{reportId}/approve")
  public ReviewResponse approve(
      @PathVariable("reportId") Long reportId, @Valid @RequestBody ReportApproveRequest request) {

    // 검토 권한, 보고서 상태 및 버전을 Service에서 검사한다.

    // 보고서와 업무 배정의 상태를 APPROVED로 변경한다.
    return reportReviewService.approve(reportId, request);
  }

  /**
   * 제출된 업무 보고서를 반려한다.
   *
   * <p>RPT-API-09: 업무 보고서 반려.
   */
  @PostMapping("/{reportId}/reject")
  public ReviewResponse reject(
      @PathVariable("reportId") Long reportId, @Valid @RequestBody ReportRejectRequest request) {

    // 반려 사유와 보고서 버전의 유효성을 검사한다.

    // 보고서와 업무 배정의 상태를 REJECTED로 변경한다.
    return reportReviewService.reject(reportId, request);
  }
}
