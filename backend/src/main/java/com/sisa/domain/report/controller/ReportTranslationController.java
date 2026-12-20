package com.sisa.domain.report.controller;

import com.sisa.domain.report.dto.request.ReportTranslationRequest;
import com.sisa.domain.report.dto.response.ReportTranslationResponse;
import com.sisa.domain.report.service.ReportTranslationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 업무 보고서 번역 API를 제공하는 Controller. 번역문은 저장하지 않는다. */
@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.report.query", name = "enabled", havingValue = "true")
public class ReportTranslationController {

  private final ReportTranslationService translationService;

  /**
   * 업무 보고서의 메모와 반려 사유를 번역한다.
   *
   * <p>TRN-API-03: 업무 보고 번역.
   */
  @PostMapping("/{reportId}/translations")
  public ReportTranslationResponse translate(
      @PathVariable("reportId") Long reportId,
      @Valid @RequestBody ReportTranslationRequest request) {

    // 조회 권한, 언어, 호출 횟수는 Service에서 검사한다.
    return translationService.translate(reportId, request.targetLanguage());
  }
}
