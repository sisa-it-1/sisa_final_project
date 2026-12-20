package com.sisa.domain.task.dto;

/**
 * 업무 지시 번역 응답 DTO (TRN-API-04, 본사 관리자의 업무 상세).
 *
 * <p>번역문은 저장하지 않고 요청할 때마다 반환한다. sourceVersion은 번역한 원문의 업무(Task) 버전이다.
 */
public record TaskTranslationResponse(

    // 번역한 업무 ID
    Long taskId,

    // 번역한 원문의 업무 버전
    Long sourceVersion,

    // 번역한 언어 코드
    String targetLanguage,

    // 번역된 제목
    String translatedTitle,

    // 번역된 본문 (본문이 없으면 null)
    String translatedContent) {}
