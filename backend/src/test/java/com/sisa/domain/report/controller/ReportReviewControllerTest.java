package com.sisa.domain.report.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.report.dto.request.ReportApproveRequest;
import com.sisa.domain.report.dto.request.ReportRejectRequest;
import com.sisa.domain.report.dto.response.ReviewResponse;
import com.sisa.domain.report.entity.ReportStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportReviewService;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 업무 보고서 승인 및 반려 API 테스트 (RPT-API-08~09). */
class ReportReviewControllerTest {

  private static final Long REPORT_ID = 701L;

  private static final String APPROVE_URL = "/api/reports/701/approve";

  private static final String REJECT_URL = "/api/reports/701/reject";

  private static final Instant REVIEWED_AT = Instant.parse("2026-12-15T01:00:00Z");

  // 정상 승인 요청 JSON
  private static final String APPROVE_REQUEST =
      """
      {
        "version": 0
      }
      """;

  // 정상 반려 요청 JSON
  private static final String REJECT_REQUEST =
      """
      {
        "reason": "사진을 다시 첨부해 주세요.",
        "version": 0
      }
      """;

  private MockMvc mockMvc;
  private ReportReviewService reviewService;

  /** 각 테스트 실행 전 가상 Service와 Controller를 준비한다. */
  @BeforeEach
  void setUp() {

    reviewService = mock(ReportReviewService.class);

    // 실제 서버 없이 HTTP 요청 및 예외 응답을 검증한다.
    mockMvc =
        MockMvcBuilders.standaloneSetup(new ReportReviewController(reviewService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  @DisplayName("업무 보고서를 정상적으로 승인한다")
  void approvesReport() throws Exception {

    ReviewResponse response = createApprovedResponse();

    when(reviewService.approve(eq(REPORT_ID), any(ReportApproveRequest.class)))
        .thenReturn(response);

    mockMvc
        .perform(post(APPROVE_URL).contentType(MediaType.APPLICATION_JSON).content(APPROVE_REQUEST))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("701"))
        .andExpect(jsonPath("$.status").value("APPROVED"))
        .andExpect(jsonPath("$.assignmentStatus").value("APPROVED"))
        .andExpect(jsonPath("$.reviewedBy").value("901"))
        .andExpect(jsonPath("$.version").value(1))
        .andExpect(jsonPath("$.rejectionReason").doesNotExist());

    // 요청값이 Service에 정상적으로 전달되었는지 확인한다.
    verify(reviewService).approve(REPORT_ID, new ReportApproveRequest(0L));
  }

  @Test
  @DisplayName("업무 보고서를 정상적으로 반려한다")
  void rejectsReport() throws Exception {

    ReviewResponse response = createRejectedResponse();

    when(reviewService.reject(eq(REPORT_ID), any(ReportRejectRequest.class))).thenReturn(response);

    mockMvc
        .perform(post(REJECT_URL).contentType(MediaType.APPLICATION_JSON).content(REJECT_REQUEST))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("701"))
        .andExpect(jsonPath("$.status").value("REJECTED"))
        .andExpect(jsonPath("$.assignmentStatus").value("REJECTED"))
        .andExpect(jsonPath("$.reviewedBy").value("901"))
        .andExpect(jsonPath("$.version").value(1))
        .andExpect(jsonPath("$.rejectionReason").value("사진을 다시 첨부해 주세요."));

    verify(reviewService).reject(REPORT_ID, new ReportRejectRequest("사진을 다시 첨부해 주세요.", 0L));
  }

  @Test
  @DisplayName("승인 요청의 버전이 누락되면 거부한다")
  void rejectsApprovalWithoutVersion() throws Exception {

    mockMvc
        .perform(post(APPROVE_URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    // 유효성 검사 실패 시 Service는 호출되지 않는다.
    verifyNoInteractions(reviewService);
  }

  @Test
  @DisplayName("승인 요청의 버전이 음수이면 거부한다")
  void rejectsNegativeApprovalVersion() throws Exception {

    mockMvc
        .perform(
            post(APPROVE_URL).contentType(MediaType.APPLICATION_JSON).content("{\"version\": -1}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    verifyNoInteractions(reviewService);
  }

  @Test
  @DisplayName("반려 사유가 공백이면 반려할 수 없다")
  void rejectsBlankReason() throws Exception {

    String request =
        """
        {
          "reason": "   ",
          "version": 0
        }
        """;

    mockMvc
        .perform(post(REJECT_URL).contentType(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    verifyNoInteractions(reviewService);
  }

  @Test
  @DisplayName("반려 사유가 1000자를 초과하면 거부한다")
  void rejectsTooLongReason() throws Exception {

    // 최대 허용 길이보다 한 글자 긴 반려 사유를 생성한다.
    String reason = "가".repeat(1001);

    String request = "{\"reason\":\"" + reason + "\",\"version\":0}";

    mockMvc
        .perform(post(REJECT_URL).contentType(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    verifyNoInteractions(reviewService);
  }

  @Test
  @DisplayName("반려 요청의 버전이 누락되면 거부한다")
  void rejectsRejectionWithoutVersion() throws Exception {

    String request =
        """
        {
          "reason": "사진을 다시 첨부해 주세요."
        }
        """;

    mockMvc
        .perform(post(REJECT_URL).contentType(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    verifyNoInteractions(reviewService);
  }

  @Test
  @DisplayName("승인 권한이 없으면 403 오류를 반환한다")
  void rejectsForbiddenApproval() throws Exception {

    when(reviewService.approve(eq(REPORT_ID), any(ReportApproveRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    mockMvc
        .perform(post(APPROVE_URL).contentType(MediaType.APPLICATION_JSON).content(APPROVE_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));
  }

  @Test
  @DisplayName("반려 권한이 없으면 403 오류를 반환한다")
  void rejectsForbiddenRejection() throws Exception {

    when(reviewService.reject(eq(REPORT_ID), any(ReportRejectRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    mockMvc
        .perform(post(REJECT_URL).contentType(MediaType.APPLICATION_JSON).content(REJECT_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));
  }

  @Test
  @DisplayName("보고서가 존재하지 않으면 404 오류를 반환한다")
  void rejectsMissingReport() throws Exception {

    when(reviewService.approve(eq(REPORT_ID), any(ReportApproveRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.NOT_FOUND));

    mockMvc
        .perform(post(APPROVE_URL).contentType(MediaType.APPLICATION_JSON).content(APPROVE_REQUEST))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RPT_NOT_FOUND"));
  }

  @Test
  @DisplayName("승인 시 상태 또는 버전 충돌이 발생하면 409를 반환한다")
  void rejectsApprovalConflict() throws Exception {

    when(reviewService.approve(eq(REPORT_ID), any(ReportApproveRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.STATE_CONFLICT));

    mockMvc
        .perform(post(APPROVE_URL).contentType(MediaType.APPLICATION_JSON).content(APPROVE_REQUEST))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("RPT_STATE_CONFLICT"));
  }

  @Test
  @DisplayName("반려 시 상태 또는 버전 충돌이 발생하면 409를 반환한다")
  void rejectsRejectionConflict() throws Exception {

    when(reviewService.reject(eq(REPORT_ID), any(ReportRejectRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.STATE_CONFLICT));

    mockMvc
        .perform(post(REJECT_URL).contentType(MediaType.APPLICATION_JSON).content(REJECT_REQUEST))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("RPT_STATE_CONFLICT"));
  }

  /** 정상 승인 응답을 생성한다. */
  private ReviewResponse createApprovedResponse() {

    return new ReviewResponse(
        "701", ReportStatus.APPROVED, "APPROVED", "901", REVIEWED_AT, 1L, null);
  }

  /** 정상 반려 응답을 생성한다. */
  private ReviewResponse createRejectedResponse() {

    return new ReviewResponse(
        "701", ReportStatus.REJECTED, "REJECTED", "901", REVIEWED_AT, 1L, "사진을 다시 첨부해 주세요.");
  }
}
