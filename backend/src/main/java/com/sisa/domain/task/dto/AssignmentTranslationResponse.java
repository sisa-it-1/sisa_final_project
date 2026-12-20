package com.sisa.domain.task.dto;

/**
 * 배정 업무의 업무 지시 번역 응답 DTO (TRN-API-05, 배정 업무 상세).
 *
 * <p>sourceVersion은 배정(TaskAssignment)이 아니라 제목·본문의 원본인 업무(Task)의 버전이다. 화면은
 * AssignmentDetailResponse.taskVersion과 비교한다.
 */
public record AssignmentTranslationResponse(

    // 번역을 요청한 배정 ID
    Long assignmentId,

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
