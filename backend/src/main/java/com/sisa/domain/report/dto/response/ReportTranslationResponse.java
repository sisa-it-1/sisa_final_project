package com.sisa.domain.report.dto.response;

import com.sisa.domain.translation.TranslationResult;

/**
 * 업무 보고서 번역 응답 DTO (TRN-API-03).
 *
 * <p>번역문은 저장하지 않고 요청할 때마다 반환한다. sourceVersion은 어느 버전의 원문을 번역했는지 나타낸다.
 */
public record ReportTranslationResponse(

    // 번역한 보고서 ID
    String reportId,

    // 번역한 원문의 보고서 버전
    Long sourceVersion,

    // 번역한 언어 코드
    String targetLanguage,

    // 번역된 업무 수행 결과 및 메모
    String translatedMemo,

    // 번역된 반려 사유 (반려 사유가 없으면 null)
    String translatedRejectionReason) {

  /** 보고서 상세 정보와 번역 결과를 응답 DTO로 변환한다. */
  public static ReportTranslationResponse of(
      ReportDetailResponse report, TranslationResult memo, TranslationResult rejectionReason) {

    return new ReportTranslationResponse(
        report.id(),
        report.version(),
        memo.targetLanguage().getCode(),
        memo.translatedText(),
        rejectionReason == null ? null : rejectionReason.translatedText());
  }
}
