package com.sisa.domain.report.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.report.dto.response.ReportTranslationResponse;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportTranslationService;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 업무 보고서 번역 API 테스트 (TRN-API-03). */
class ReportTranslationControllerTest {

  private static final Long REPORT_ID = 701L;

  private static final String URL = "/api/reports/701/translations";

  private MockMvc mockMvc;
  private ReportTranslationService translationService;

  /** 각 테스트 실행 전 가상 Service와 Controller를 준비한다. */
  @BeforeEach
  void setUp() {

    translationService = mock(ReportTranslationService.class);

    mockMvc =
        MockMvcBuilders.standaloneSetup(new ReportTranslationController(translationService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  @DisplayName("메모와 반려 사유의 번역문을 반환한다")
  void translatesReport() throws Exception {

    when(translationService.translate(REPORT_ID, "ko"))
        .thenReturn(
            new ReportTranslationResponse("701", 1L, "ko", "[ko] 作業完了", "[ko] 写真を追加してください"));

    mockMvc
        .perform(
            post(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\": \"ko\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value("701"))
        .andExpect(jsonPath("$.sourceVersion").value(1))
        .andExpect(jsonPath("$.targetLanguage").value("ko"))
        .andExpect(jsonPath("$.translatedMemo").value("[ko] 作業完了"))
        .andExpect(jsonPath("$.translatedRejectionReason").value("[ko] 写真を追加してください"));

    verify(translationService).translate(REPORT_ID, "ko");
  }

  @Test
  @DisplayName("번역 언어가 비어 있으면 Service를 호출하지 않는다")
  void rejectsBlankLanguage() throws Exception {

    mockMvc
        .perform(
            post(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\": \" \"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    verifyNoInteractions(translationService);
  }

  @Test
  @DisplayName("조회할 수 없는 보고서는 404를 반환한다")
  void returnsNotFound() throws Exception {

    when(translationService.translate(REPORT_ID, "ko"))
        .thenThrow(new BusinessException(ReportErrorCode.NOT_FOUND));

    mockMvc
        .perform(
            post(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\": \"ko\"}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RPT_NOT_FOUND"));
  }

  @Test
  @DisplayName("호출 횟수를 넘으면 429를 반환한다")
  void returnsTooManyRequests() throws Exception {

    when(translationService.translate(REPORT_ID, "ko"))
        .thenThrow(new BusinessException(TranslationErrorCode.RATE_LIMITED));

    mockMvc
        .perform(
            post(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\": \"ko\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("TRN_RATE_LIMITED"));
  }
}
