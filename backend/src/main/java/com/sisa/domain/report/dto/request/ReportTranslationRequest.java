package com.sisa.domain.report.dto.request;

import jakarta.validation.constraints.NotBlank;

/** 업무 보고서 번역 요청 DTO (TRN-API-03). 지원 언어 확인은 번역 Service에서 한다. */
public record ReportTranslationRequest(

    // 번역할 언어 코드 ("ko", "ja", "en")
    @NotBlank String targetLanguage) {}
