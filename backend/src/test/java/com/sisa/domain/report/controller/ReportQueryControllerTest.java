package com.sisa.domain.report.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.report.dto.response.ReportAttachmentResponse;
import com.sisa.domain.report.dto.response.ReportDetailResponse;
import com.sisa.domain.report.dto.response.ReportPageResponse;
import com.sisa.domain.report.dto.response.ReportSummary;
import com.sisa.domain.report.entity.ReportStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportQueryService;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.error.GlobalExceptionHandler;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 업무 보고서 조회 Controller 테스트 (RPT-API-05~07). */
class ReportQueryControllerTest {

  // 테스트에서 공통으로 사용하는 ID
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long REPORT_ID = 701L;
  private static final Long BRANCH_ID = 501L;

  // 보고서 제출 시각 (UTC)
  private static final Instant SUBMITTED_AT = Instant.parse("2026-12-15T00:00:00Z");

  private MockMvc mockMvc;
  private ReportQueryService queryService;

  /** 각 테스트 실행 전에 Controller와 가상 Service를 준비한다. */
  @BeforeEach
  void setUp() {

    // 실제 Service 대신 Mockito 객체를 사용한다.
    queryService = mock(ReportQueryService.class);

    // 실제 서버를 실행하지 않고 HTTP 요청을 테스트한다.
    mockMvc =
        MockMvcBuilders.standaloneSetup(new ReportQueryController(queryService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  @DisplayName("업무 보고 이력을 페이지 단위로 조회한다")
  void getsReportHistory() throws Exception {

    ReportPageResponse<ReportSummary> response = createPageResponse();

    when(queryService.getHistory(ASSIGNMENT_ID, 0, 20)).thenReturn(response);

    mockMvc
        .perform(get("/api/assignments/301/reports").param("page", "0").param("size", "20"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value("701"))
        .andExpect(jsonPath("$.items[0].assignmentId").value("301"))
        .andExpect(jsonPath("$.items[0].revisionNo").value(1))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20))
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.totalPages").value(1));

    // 요청값이 Service에 정상적으로 전달되었는지 확인한다.
    verify(queryService).getHistory(ASSIGNMENT_ID, 0, 20);
  }

  @Test
  @DisplayName("페이지 요청값을 생략할 수 있다")
  void getsHistoryWithoutPageParameters() throws Exception {

    ReportPageResponse<ReportSummary> response = createPageResponse();

    when(queryService.getHistory(ASSIGNMENT_ID, null, null)).thenReturn(response);

    mockMvc
        .perform(get("/api/assignments/301/reports"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20));

    // 생략된 요청값은 null로 전달하고 Service에서 기본값을 처리한다.
    verify(queryService).getHistory(ASSIGNMENT_ID, null, null);
  }

  @Test
  @DisplayName("보고서 상세 정보와 첨부파일을 조회한다")
  void getsReportDetail() throws Exception {

    ReportDetailResponse response = createDetailResponse();

    when(queryService.getDetail(REPORT_ID)).thenReturn(response);

    mockMvc
        .perform(get("/api/reports/701"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("701"))
        .andExpect(jsonPath("$.assignmentId").value("301"))
        .andExpect(jsonPath("$.memo").value("업무 수행 완료"))
        .andExpect(jsonPath("$.status").value("SUBMITTED"))
        .andExpect(jsonPath("$.submittedBy").value("201"))
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.attachments[0].id").value("801"))
        .andExpect(jsonPath("$.attachments[0].contentUrl").value("/api/attachments/801/content"))
        .andExpect(jsonPath("$.attachments[0].storageKey").doesNotExist());

    // 보고서 ID가 Service에 정상적으로 전달되었는지 확인한다.
    verify(queryService).getDetail(REPORT_ID);
  }

  @Test
  @DisplayName("선택한 지점의 승인 대기 보고서를 조회한다")
  void getsReviewQueue() throws Exception {

    ReportPageResponse<ReportSummary> response = createPageResponse();

    when(queryService.getReviewQueue(BRANCH_ID, 0, 20)).thenReturn(response);

    mockMvc
        .perform(
            get("/api/reports/review-queue")
                .param("branchId", "501")
                .param("page", "0")
                .param("size", "20"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value("701"))
        .andExpect(jsonPath("$.items[0].status").value("SUBMITTED"))
        .andExpect(jsonPath("$.totalElements").value(1));

    // 지점 ID 및 페이지 정보가 정상적으로 전달되어야 한다.
    verify(queryService).getReviewQueue(BRANCH_ID, 0, 20);

    // review-queue가 보고서 ID로 잘못 처리되지 않는지 확인한다.
    verify(queryService, never()).getDetail(anyLong());
  }

  @Test
  @DisplayName("지점 및 페이지 요청값을 생략할 수 있다")
  void getsReviewQueueWithoutParameters() throws Exception {

    ReportPageResponse<ReportSummary> response = new ReportPageResponse<>(List.of(), 0, 20, 0L, 0);

    when(queryService.getReviewQueue(null, null, null)).thenReturn(response);

    mockMvc
        .perform(get("/api/reports/review-queue"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.totalElements").value(0))
        .andExpect(jsonPath("$.totalPages").value(0));

    verify(queryService).getReviewQueue(null, null, null);
  }

  @Test
  @DisplayName("보고서 조회 권한이 없으면 403 오류를 반환한다")
  void rejectsForbiddenDetail() throws Exception {

    when(queryService.getDetail(REPORT_ID))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    mockMvc
        .perform(get("/api/reports/701"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));
  }

  @Test
  @DisplayName("존재하지 않는 보고서를 조회하면 404 오류를 반환한다")
  void rejectsMissingReport() throws Exception {

    when(queryService.getDetail(REPORT_ID))
        .thenThrow(new BusinessException(ReportErrorCode.NOT_FOUND));

    mockMvc
        .perform(get("/api/reports/701"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RPT_NOT_FOUND"));
  }

  @Test
  @DisplayName("잘못된 페이지 요청은 400 오류를 반환한다")
  void rejectsInvalidPage() throws Exception {

    when(queryService.getHistory(ASSIGNMENT_ID, -1, 20))
        .thenThrow(new BusinessException(CommonErrorCode.VALIDATION_FAILED));

    mockMvc
        .perform(get("/api/assignments/301/reports").param("page", "-1").param("size", "20"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));
  }

  @Test
  @DisplayName("숫자가 아닌 보고서 ID는 400 오류를 반환한다")
  void rejectsInvalidReportIdFormat() throws Exception {

    mockMvc.perform(get("/api/reports/abc")).andExpect(status().isBadRequest());

    // 잘못된 ID 형식은 Service에 전달되지 않아야 한다.
    verifyNoInteractions(queryService);
  }

  @Test
  @DisplayName("검토 권한이 없으면 승인 대기 목록 조회를 거부한다")
  void rejectsForbiddenReviewQueue() throws Exception {

    when(queryService.getReviewQueue(null, null, null))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    mockMvc
        .perform(get("/api/reports/review-queue"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));
  }

  /** 테스트에 사용할 보고서 목록 응답을 생성한다. */
  private ReportPageResponse<ReportSummary> createPageResponse() {

    ReportSummary summary =
        new ReportSummary("701", "301", 1, ReportStatus.SUBMITTED, "201", SUBMITTED_AT, 0L);

    return new ReportPageResponse<>(List.of(summary), 0, 20, 1L, 1);
  }

  /** 테스트에 사용할 보고서 상세 응답을 생성한다. */
  private ReportDetailResponse createDetailResponse() {

    ReportAttachmentResponse attachment =
        new ReportAttachmentResponse(
            "801", "work_photo.jpg", "image/jpeg", 102400L, "/api/attachments/801/content");

    return new ReportDetailResponse(
        "701",
        "301",
        1,
        "업무 수행 완료",
        ReportStatus.SUBMITTED,
        "201",
        SUBMITTED_AT,
        null,
        null,
        null,
        0L,
        List.of(attachment));
  }
}
