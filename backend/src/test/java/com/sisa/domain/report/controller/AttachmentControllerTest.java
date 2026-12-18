package com.sisa.domain.report.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.report.dto.response.AttachmentResponse;
import com.sisa.domain.report.entity.ReportAttachmentStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.AttachmentContentService;
import com.sisa.domain.report.service.AttachmentContentService.AttachmentContent;
import com.sisa.domain.report.service.AttachmentDeleteService;
import com.sisa.domain.report.service.AttachmentService;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.GlobalExceptionHandler;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

/** 업무 보고서 사진 첨부 및 관리 API 테스트 (RPT-API-01~03). */
class AttachmentControllerTest {

  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long ATTACHMENT_ID = 801L;

  private static final String UPLOAD_URL = "/api/assignments/301/attachments";

  private static final String CONTENT_URL = "/api/attachments/801/content";

  private static final String DELETE_URL = "/api/attachments/801";

  // HTTP 전송 검증을 위한 가상의 파일 데이터
  private static final byte[] IMAGE_CONTENT = new byte[] {1, 2, 3, 4, 5};

  private static final Instant EXPIRES_AT = Instant.parse("2026-12-16T00:00:00Z");

  private MockMvc mockMvc;
  private AttachmentService attachmentService;
  private AttachmentContentService contentService;
  private AttachmentDeleteService deleteService;

  /** 테스트에서 사용할 가상 Service와 Controller를 준비한다. */
  @BeforeEach
  void setUp() {

    attachmentService = mock(AttachmentService.class);
    contentService = mock(AttachmentContentService.class);
    deleteService = mock(AttachmentDeleteService.class);

    mockMvc =
        MockMvcBuilders.standaloneSetup(
                new AttachmentController(attachmentService, contentService, deleteService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @Test
  @DisplayName("사진을 정상적으로 업로드한다")
  void uploadsAttachment() throws Exception {

    AttachmentResponse response =
        new AttachmentResponse(
            "801",
            "301",
            ReportAttachmentStatus.STAGED,
            "work_photo.jpg",
            "image/jpeg",
            IMAGE_CONTENT.length,
            EXPIRES_AT);

    when(attachmentService.upload(eq(ASSIGNMENT_ID), any(MultipartFile.class)))
        .thenReturn(response);

    MockMultipartFile file = createFile();

    mockMvc
        .perform(multipart(UPLOAD_URL).file(file))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value("801"))
        .andExpect(jsonPath("$.assignmentId").value("301"))
        .andExpect(jsonPath("$.status").value("STAGED"))
        .andExpect(jsonPath("$.originalName").value("work_photo.jpg"))
        .andExpect(jsonPath("$.contentType").value("image/jpeg"))
        .andExpect(jsonPath("$.sizeBytes").value(5))
        .andExpect(jsonPath("$.storageKey").doesNotExist());

    // 업로드한 파일과 업무 배정 ID가 정상적으로 전달되는지 확인한다.
    verify(attachmentService).upload(ASSIGNMENT_ID, file);
  }

  @Test
  @DisplayName("사진이 누락되면 업로드를 거부한다")
  void rejectsMissingFile() throws Exception {

    mockMvc.perform(multipart(UPLOAD_URL)).andExpect(status().isBadRequest());

    verifyNoInteractions(attachmentService);
  }

  @Test
  @DisplayName("잘못된 이미지 파일은 업로드할 수 없다")
  void rejectsInvalidFile() throws Exception {

    assertUploadError(ReportErrorCode.FILE_INVALID);
  }

  @Test
  @DisplayName("파일의 최대 허용 용량을 초과하면 413을 반환한다")
  void rejectsTooLargeFile() throws Exception {

    assertUploadError(ReportErrorCode.FILE_TOO_LARGE);
  }

  @Test
  @DisplayName("지원하지 않는 이미지 형식은 415를 반환한다")
  void rejectsUnsupportedFileType() throws Exception {

    assertUploadError(ReportErrorCode.FILE_TYPE_UNSUPPORTED);
  }

  @Test
  @DisplayName("업로드 권한이 없으면 403을 반환한다")
  void rejectsForbiddenUpload() throws Exception {

    assertUploadError(ReportErrorCode.FORBIDDEN);
  }

  @Test
  @DisplayName("파일 저장소에 장애가 발생하면 503을 반환한다")
  void rejectsStorageUnavailable() throws Exception {

    assertUploadError(ReportErrorCode.STORAGE_UNAVAILABLE);
  }

  @Test
  @DisplayName("사진의 실제 이미지 데이터를 조회한다")
  void getsAttachmentContent() throws Exception {

    AttachmentContent response =
        new AttachmentContent("work_photo.jpg", "image/jpeg", IMAGE_CONTENT.length, IMAGE_CONTENT);

    when(contentService.getContent(ATTACHMENT_ID)).thenReturn(response);

    mockMvc
        .perform(get(CONTENT_URL))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.IMAGE_JPEG))
        .andExpect(content().bytes(IMAGE_CONTENT))
        .andExpect(header().string("Content-Length", "5"))
        .andExpect(header().string("Cache-Control", containsString("no-store")))
        .andExpect(header().string("Cache-Control", containsString("private")))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"));

    // 첨부파일 조회 요청이 정상적으로 전달되는지 확인한다.
    verify(contentService).getContent(ATTACHMENT_ID);
  }

  @Test
  @DisplayName("사진 조회 권한이 없으면 403을 반환한다")
  void rejectsForbiddenRead() throws Exception {

    assertContentError(ReportErrorCode.FORBIDDEN);
  }

  @Test
  @DisplayName("존재하지 않는 사진을 조회하면 404를 반환한다")
  void rejectsMissingAttachment() throws Exception {

    assertContentError(ReportErrorCode.NOT_FOUND);
  }

  @Test
  @DisplayName("만료된 임시 사진을 조회하면 409를 반환한다")
  void rejectsExpiredAttachment() throws Exception {

    assertContentError(ReportErrorCode.ATTACHMENT_CONFLICT);
  }

  @Test
  @DisplayName("임시 첨부파일을 정상적으로 삭제한다")
  void deletesAttachment() throws Exception {

    mockMvc
        .perform(delete(DELETE_URL))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));

    // 삭제 요청이 올바른 첨부파일 ID로 전달되어야 한다.
    verify(deleteService).delete(ATTACHMENT_ID);
  }

  @Test
  @DisplayName("사진 삭제 권한이 없으면 403을 반환한다")
  void rejectsForbiddenDelete() throws Exception {

    assertDeleteError(ReportErrorCode.FORBIDDEN);
  }

  @Test
  @DisplayName("존재하지 않는 사진을 삭제하면 404를 반환한다")
  void rejectsMissingDelete() throws Exception {

    assertDeleteError(ReportErrorCode.NOT_FOUND);
  }

  @Test
  @DisplayName("보고서에 연결된 사진은 삭제할 수 없다")
  void rejectsAttachedDelete() throws Exception {

    assertDeleteError(ReportErrorCode.ATTACHMENT_CONFLICT);
  }

  /** 테스트용 multipart 파일을 생성한다. */
  private MockMultipartFile createFile() {

    return new MockMultipartFile("file", "work_photo.jpg", "image/jpeg", IMAGE_CONTENT);
  }

  /** 업로드 오류의 HTTP 상태 및 오류 코드를 검증한다. */
  private void assertUploadError(ReportErrorCode errorCode) throws Exception {

    when(attachmentService.upload(eq(ASSIGNMENT_ID), any(MultipartFile.class)))
        .thenThrow(new BusinessException(errorCode));

    mockMvc
        .perform(multipart(UPLOAD_URL).file(createFile()))
        .andExpect(status().is(errorCode.getStatus().value()))
        .andExpect(jsonPath("$.code").value(errorCode.getCode()));
  }

  /** 조회 오류의 HTTP 상태 및 오류 코드를 검증한다. */
  private void assertContentError(ReportErrorCode errorCode) throws Exception {

    when(contentService.getContent(ATTACHMENT_ID)).thenThrow(new BusinessException(errorCode));

    mockMvc
        .perform(get(CONTENT_URL))
        .andExpect(status().is(errorCode.getStatus().value()))
        .andExpect(jsonPath("$.code").value(errorCode.getCode()));
  }

  /** 삭제 오류의 HTTP 상태 및 오류 코드를 검증한다. */
  private void assertDeleteError(ReportErrorCode errorCode) throws Exception {

    // 반환값이 없는 void 메서드는 doThrow를 사용한다.
    doThrow(new BusinessException(errorCode)).when(deleteService).delete(ATTACHMENT_ID);

    mockMvc
        .perform(delete(DELETE_URL))
        .andExpect(status().is(errorCode.getStatus().value()))
        .andExpect(jsonPath("$.code").value(errorCode.getCode()));
  }
}
