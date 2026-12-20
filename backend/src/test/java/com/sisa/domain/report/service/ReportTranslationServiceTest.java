package com.sisa.domain.report.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.report.dto.response.ReportDetailResponse;
import com.sisa.domain.report.dto.response.ReportTranslationResponse;
import com.sisa.domain.report.entity.ReportStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportQueryAccess.QueryContext;
import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.client.FakeTranslationClient;
import com.sisa.domain.translation.client.TranslationClient;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.domain.translation.ratelimit.TranslationRateLimiter;
import com.sisa.domain.translation.service.TranslationService;
import com.sisa.global.error.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 업무 보고서 번역 Service 테스트 (TRN-API-03). 실제 Azure 대신 FakeTranslationClient를 사용한다. */
class ReportTranslationServiceTest {

  private static final Long TENANT_ID = 101L;
  private static final Long USER_ID = 201L;
  private static final Long REPORT_ID = 701L;

  private ReportQueryService queryService;
  private ReportQueryAccess queryAccess;
  private TranslationRateLimiter rateLimiter;
  private FakeTranslationClient fakeClient;
  private ReportTranslationService translationService;

  /** 각 테스트마다 가상 조회 Service와 새 번역 클라이언트를 준비한다. */
  @BeforeEach
  void setUp() {

    queryService = mock(ReportQueryService.class);
    queryAccess = mock(ReportQueryAccess.class);
    rateLimiter = mock(TranslationRateLimiter.class);
    fakeClient = new FakeTranslationClient();

    translationService =
        new ReportTranslationService(
            queryService, queryAccess, new TranslationService(fakeClient), rateLimiter);

    when(queryAccess.requireReader()).thenReturn(new QueryContext(TENANT_ID, USER_ID));
  }

  @Test
  @DisplayName("반려된 보고서는 메모와 반려 사유를 함께 번역하고 횟수는 1회로 센다")
  void translatesMemoAndRejectionReason() {

    when(queryService.getDetail(REPORT_ID))
        .thenReturn(detail(ReportStatus.REJECTED, "作業が完了しました", "写真を追加してください", 1L));

    ReportTranslationResponse response = translationService.translate(REPORT_ID, "ko");

    assertThat(response.reportId()).isEqualTo("701");
    assertThat(response.sourceVersion()).isEqualTo(1L);
    assertThat(response.targetLanguage()).isEqualTo("ko");
    assertThat(response.translatedMemo()).isEqualTo("[ko] 作業が完了しました");
    assertThat(response.translatedRejectionReason()).isEqualTo("[ko] 写真を追加してください");
    assertThat(fakeClient.getCallCount()).isEqualTo(2);

    // 메모와 반려 사유를 번역해도 호출 횟수는 1회만 센다.
    verify(rateLimiter).acquire(USER_ID);
  }

  @Test
  @DisplayName("반려 사유가 없는 보고서는 메모만 번역한다")
  void translatesOnlyMemoWithoutRejectionReason() {

    when(queryService.getDetail(REPORT_ID))
        .thenReturn(detail(ReportStatus.SUBMITTED, "作業が完了しました", null, 0L));

    ReportTranslationResponse response = translationService.translate(REPORT_ID, "en");

    assertThat(response.sourceVersion()).isZero();
    assertThat(response.translatedMemo()).isEqualTo("[en] 作業が完了しました");
    assertThat(response.translatedRejectionReason()).isNull();
    assertThat(fakeClient.getCallCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("조회 권한이 없으면 횟수를 세지 않고 번역하지 않는다")
  void rejectsReportWithoutReadPermission() {

    when(queryService.getDetail(REPORT_ID))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    assertThatThrownBy(() -> translationService.translate(REPORT_ID, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(rateLimiter);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("다른 회사 또는 없는 보고서는 NOT_FOUND이고 번역하지 않는다")
  void rejectsMissingReport() {

    when(queryService.getDetail(REPORT_ID))
        .thenThrow(new BusinessException(ReportErrorCode.NOT_FOUND));

    assertThatThrownBy(() -> translationService.translate(REPORT_ID, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(ReportErrorCode.NOT_FOUND);

    verifyNoInteractions(rateLimiter);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("지원하지 않는 언어는 횟수를 세지 않고 거부한다")
  void rejectsUnsupportedLanguage() {

    when(queryService.getDetail(REPORT_ID))
        .thenReturn(detail(ReportStatus.SUBMITTED, "作業が完了しました", null, 0L));

    assertThatThrownBy(() -> translationService.translate(REPORT_ID, "fr"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.LANGUAGE_UNSUPPORTED);

    verifyNoInteractions(rateLimiter);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("호출 횟수를 넘으면 번역 API를 호출하지 않는다")
  void doesNotTranslateWhenRateLimited() {

    when(queryService.getDetail(REPORT_ID))
        .thenReturn(detail(ReportStatus.SUBMITTED, "作業が完了しました", null, 0L));
    doThrow(new BusinessException(TranslationErrorCode.RATE_LIMITED))
        .when(rateLimiter)
        .acquire(any());

    assertThatThrownBy(() -> translationService.translate(REPORT_ID, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMITED);

    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("번역 서비스가 실패하면 오류를 그대로 전달한다")
  void propagatesProviderFailure() {

    when(queryService.getDetail(REPORT_ID))
        .thenReturn(detail(ReportStatus.SUBMITTED, "作業が完了しました", null, 0L));
    fakeClient.willFail();

    assertThatThrownBy(() -> translationService.translate(REPORT_ID, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.PROVIDER_UNAVAILABLE);
  }

  @Test
  @DisplayName("호출 횟수를 확인할 수 없으면(Redis 장애) 503이고 번역 API를 호출하지 않는다")
  void doesNotTranslateWhenRateLimitIsUnavailable() {

    when(queryService.getDetail(REPORT_ID))
        .thenReturn(detail(ReportStatus.REJECTED, "作業が完了しました", "写真を追加してください", 1L));
    doThrow(new BusinessException(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE))
        .when(rateLimiter)
        .acquire(any());

    assertThatThrownBy(() -> translationService.translate(REPORT_ID, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE);

    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("메모 번역 후 반려 사유 번역이 실패하면 일부 결과를 반환하지 않고 503을 전달한다")
  void failsWholeRequestWhenSecondTranslationFails() {

    // 첫 번째 호출(메모)은 성공하고, 두 번째 호출(반려 사유)은 실패하는 번역 클라이언트
    AtomicInteger calls = new AtomicInteger();
    TranslationClient secondCallFails =
        (String text, Language language) -> {
          if (calls.incrementAndGet() == 2) {
            throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
          }
          return new TranslationResult("[" + language.getCode() + "] " + text, language);
        };
    ReportTranslationService service =
        new ReportTranslationService(
            queryService, queryAccess, new TranslationService(secondCallFails), rateLimiter);

    when(queryService.getDetail(REPORT_ID))
        .thenReturn(detail(ReportStatus.REJECTED, "作業が完了しました", "写真を追加してください", 1L));

    // 예외가 발생하므로 메모만 번역된 응답은 반환되지 않는다.
    assertThatThrownBy(() -> service.translate(REPORT_ID, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.PROVIDER_UNAVAILABLE);

    assertThat(calls.get()).isEqualTo(2);

    // 두 번째 번역이 실패해도 호출 횟수는 1회만 센다.
    verify(rateLimiter, times(1)).acquire(USER_ID);
  }

  /** 테스트용 보고서 상세 응답을 만든다. */
  private ReportDetailResponse detail(
      ReportStatus status, String memo, String rejectionReason, Long version) {

    return new ReportDetailResponse(
        "701",
        "301",
        1,
        memo,
        status,
        "201",
        Instant.parse("2026-12-15T00:00:00Z"),
        rejectionReason == null ? null : "901",
        rejectionReason == null ? null : Instant.parse("2026-12-15T01:00:00Z"),
        rejectionReason,
        version,
        List.of());
  }
}
