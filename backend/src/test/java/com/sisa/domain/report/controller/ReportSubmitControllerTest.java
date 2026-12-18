package com.sisa.domain.report.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.report.dto.request.ReportSubmitRequest;
import com.sisa.domain.report.dto.response.ReportSubmitResponse;
import com.sisa.domain.report.entity.ReportStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.ReportService;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 업무 보고서 제출 및 재제출 API 테스트 (RPT-API-04). */
class ReportSubmitControllerTest {

  private static final Long ASSIGNMENT_ID = 301L;

  private static final String URL = "/api/assignments/301/reports";

  private static final Instant SUBMITTED_AT = Instant.parse("2026-12-15T00:00:00Z");

  // 정상적인 보고서 제출 요청 JSON
  private static final String VALID_REQUEST =
      """
      {
        "memo": "업무 수행 완료",
        "attachmentIds": ["801"],
        "assignmentVersion": 1
      }
      """;

  private MockMvc mockMvc;
  private ReportService reportService;

  /** 각 테스트에서 사용할 Controller 및 가상 Service를 준비한다. */
  @BeforeEach
  void setUp() {

    reportService = mock(ReportService.class);

    // 기존 프로젝트의 공통 예외 처리기를 연결한다.
    mockMvc =
        MockMvcBuilders.standaloneSetup(new ReportSubmitController(reportService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  @DisplayName("업무 보고서를 정상적으로 최초 제출한다")
  void submitsReport() throws Exception {

    ReportSubmitResponse response = createResponse(1);

    when(reportService.submit(eq(ASSIGNMENT_ID), any(ReportSubmitRequest.class)))
        .thenReturn(response);

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value("701"))
        .andExpect(jsonPath("$.assignmentId").value("301"))
        .andExpect(jsonPath("$.revisionNo").value(1))
        .andExpect(jsonPath("$.status").value("SUBMITTED"))
        .andExpect(jsonPath("$.assignmentStatus").value("IN_REVIEW"))
        .andExpect(jsonPath("$.version").value(0));

    // JSON 요청이 올바른 DTO로 변환되어 전달되는지 확인한다.
    verify(reportService)
        .submit(ASSIGNMENT_ID, new ReportSubmitRequest("업무 수행 완료", List.of("801"), 1L));
  }

  @Test
  @DisplayName("재제출된 보고서의 새로운 회차를 반환한다")
  void resubmitsReport() throws Exception {

    ReportSubmitResponse response = createResponse(2);

    when(reportService.submit(eq(ASSIGNMENT_ID), any(ReportSubmitRequest.class)))
        .thenReturn(response);

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.revisionNo").value(2))
        .andExpect(jsonPath("$.status").value("SUBMITTED"))
        .andExpect(jsonPath("$.assignmentStatus").value("IN_REVIEW"));
  }

  @Test
  @DisplayName("메모가 비어 있으면 제출을 거부한다")
  void rejectsBlankMemo() throws Exception {

    String request =
        """
        {
          "memo": "",
          "attachmentIds": ["801"],
          "assignmentVersion": 1
        }
        """;

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    // 유효성 검사에 실패하면 Service를 호출하지 않는다.
    verifyNoInteractions(reportService);
  }

  @Test
  @DisplayName("첨부파일이 없으면 제출을 거부한다")
  void rejectsMissingAttachments() throws Exception {

    String request =
        """
        {
          "memo": "업무 수행 완료",
          "assignmentVersion": 1
        }
        """;

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    verifyNoInteractions(reportService);
  }

  @Test
  @DisplayName("첨부파일이 3개를 초과하면 제출을 거부한다")
  void rejectsTooManyAttachments() throws Exception {

    String request =
        """
        {
          "memo": "업무 수행 완료",
          "attachmentIds": ["801", "802", "803", "804"],
          "assignmentVersion": 1
        }
        """;

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    verifyNoInteractions(reportService);
  }

  @Test
  @DisplayName("업무 배정 버전이 음수이면 제출을 거부한다")
  void rejectsNegativeVersion() throws Exception {

    String request =
        """
        {
          "memo": "업무 수행 완료",
          "attachmentIds": ["801"],
          "assignmentVersion": -1
        }
        """;

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    verifyNoInteractions(reportService);
  }

  @Test
  @DisplayName("업무 보고 제출 권한이 없으면 403을 반환한다")
  void rejectsForbiddenSubmission() throws Exception {

    // Service에서 제출 권한 오류가 발생하는 상황을 가정한다.
    when(reportService.submit(eq(ASSIGNMENT_ID), any(ReportSubmitRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("RPT_FORBIDDEN"));
  }

  @Test
  @DisplayName("업무 배정이 존재하지 않으면 404를 반환한다")
  void rejectsMissingAssignment() throws Exception {

    when(reportService.submit(eq(ASSIGNMENT_ID), any(ReportSubmitRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.NOT_FOUND));

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RPT_NOT_FOUND"));
  }

  @Test
  @DisplayName("업무 상태 또는 버전이 변경되면 409를 반환한다")
  void rejectsStateConflict() throws Exception {

    when(reportService.submit(eq(ASSIGNMENT_ID), any(ReportSubmitRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.STATE_CONFLICT));

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("RPT_STATE_CONFLICT"));
  }

  @Test
  @DisplayName("첨부파일 상태가 올바르지 않으면 409를 반환한다")
  void rejectsAttachmentConflict() throws Exception {

    when(reportService.submit(eq(ASSIGNMENT_ID), any(ReportSubmitRequest.class)))
        .thenThrow(new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT));

    mockMvc
        .perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("RPT_ATTACHMENT_CONFLICT"));
  }

  /** 테스트에서 사용할 보고서 제출 응답을 생성한다. */
  private ReportSubmitResponse createResponse(int revisionNo) {

    return new ReportSubmitResponse(
        "701", "301", revisionNo, ReportStatus.SUBMITTED, "IN_REVIEW", 0L, SUBMITTED_AT);
  }
}
