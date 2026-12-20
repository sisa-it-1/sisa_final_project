package com.sisa.domain.report.service;

import com.sisa.domain.report.dto.response.ReportDetailResponse;
import com.sisa.domain.report.dto.response.ReportTranslationResponse;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportQueryAccess.QueryContext;
import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.ratelimit.TranslationRateLimiter;
import com.sisa.domain.translation.service.TranslationService;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;

/**
 * 업무 보고서의 메모와 반려 사유를 공통 번역 서비스로 번역한다 (TRN-API-03).
 *
 * <p>순서는 「상세 조회 권한 확인 → 번역 언어 확인 → 호출 횟수 확인 → 번역」이다. 권한이 없거나 지원하지 않는 언어이면 횟수를 세지 않는다. 메모와 반려 사유를 함께
 * 번역해도 1회로 센다.
 *
 * <p>외부 API를 기다리므로 DB 트랜잭션 밖에서 번역한다. 원문은 상세 조회와 같은 짧은 읽기 트랜잭션에서 가져온다. 번역에 실패해도 보고서는 변경하지 않는다.
 */
@RequiredArgsConstructor
public class ReportTranslationService {

  private final ReportQueryService queryService;
  private final ReportQueryAccess queryAccess;
  private final TranslationService translationService;
  private final TranslationRateLimiter rateLimiter;

  /** 보고서의 메모와 반려 사유를 지정한 언어로 번역한다. */
  public ReportTranslationResponse translate(Long reportId, String targetLanguage) {

    // 상세 조회와 같은 조건(현재 회사, 본인 또는 검토 권한)으로 원문을 가져온다.
    ReportDetailResponse report = queryService.getDetail(reportId);

    // 지원하지 않는 언어이면 횟수를 세기 전에 거부한다.
    Language.from(targetLanguage);

    // 로그인한 사용자별로 호출 횟수를 센다. (게시판 번역과 합산)
    QueryContext context = queryAccess.requireReader();
    if (context == null || context.userId() == null) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }
    rateLimiter.acquire(context.userId());

    TranslationResult memo = translationService.translate(report.memo(), targetLanguage);

    // 반려 사유는 반려된 보고서에만 있다.
    TranslationResult rejectionReason =
        hasText(report.rejectionReason())
            ? translationService.translate(report.rejectionReason(), targetLanguage)
            : null;

    return ReportTranslationResponse.of(report, memo, rejectionReason);
  }

  private static boolean hasText(String text) {
    return text != null && !text.isBlank();
  }
}
