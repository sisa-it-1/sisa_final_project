package com.sisa.domain.task.dto;

import jakarta.validation.constraints.NotBlank;

/** 업무 지시 번역 요청 DTO (TRN-API-04, TRN-API-05). 지원 언어 확인은 번역 Service에서 한다. */
public record TaskTranslationRequest(

    // 번역할 언어 코드 ("ko", "ja", "en")
    @NotBlank String targetLanguage) {}
