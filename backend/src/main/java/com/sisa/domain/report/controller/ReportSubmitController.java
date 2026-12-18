package com.sisa.domain.report.controller;

import com.sisa.domain.report.dto.request.ReportSubmitRequest;
import com.sisa.domain.report.dto.response.ReportSubmitResponse;
import com.sisa.domain.report.service.ReportService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 업무 보고서의 제출 및 재제출 API를 제공하는 Controller. */
@RestController
@RequestMapping("/api/assignments")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.report.submit", name = "enabled", havingValue = "true")
public class ReportSubmitController {

  private final ReportService reportService;

  /**
   * 업무 보고서를 최초 제출하거나 반려된 보고서를 재제출한다.
   *
   * <p>RPT-API-04: 업무 보고서 제출 및 재제출.
   */
  @PostMapping("/{assignmentId}/reports")
  @ResponseStatus(HttpStatus.CREATED)
  public ReportSubmitResponse submit(
      @PathVariable("assignmentId") Long assignmentId,
      @Valid @RequestBody ReportSubmitRequest request) {

    // 요청 DTO의 메모, 첨부파일 및 업무 배정 버전을 검증한다.
    // 실제 제출 권한과 업무 상태는 Service에서 검사한다.

    // 보고서 저장 및 업무 배정 상태 변경을 수행한다.
    return reportService.submit(assignmentId, request);
  }
}
