package com.sisa.domain.report.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.service.AttachmentContentService.AttachmentContent;
import com.sisa.domain.report.service.AttachmentReadAccess.ReadContext;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

/** 업무 보고서 첨부파일 조회 서비스 테스트 (RPT-API-02). */
class AttachmentContentServiceTest {

  private ReportAttachmentRepository repository;
  private FileStorage storage;
  private AttachmentReadAccess readAccess;
  private AttachmentContentService service;

  // 테스트에 사용할 회사, 사용자 및 업무 ID
  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 10L;
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long REPORT_ID = 701L;
  private static final Long ATTACHMENT_ID = 801L;

  // 테스트에 사용할 고정 시각
  private static final Instant NOW = Instant.parse("2026-12-14T01:00:00Z");

  private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

  private static final String STORAGE_KEY = "12345678-1234-1234-1234-123456789abc";

  // 실제 이미지 대신 조회 검증에 사용할 바이너리 데이터
  private static final byte[] CONTENT = {1, 2, 3, 4, 5};

  private static final ReadContext CONTEXT = new ReadContext(TENANT_ID, USER_ID);

  /** 각 테스트에 필요한 객체를 초기화한다. */
  @BeforeEach
  void setUp() {

    repository = mock(ReportAttachmentRepository.class);
    storage = mock(FileStorage.class);
    readAccess = mock(AttachmentReadAccess.class);

    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    service = new AttachmentContentService(repository, storage, readAccess, clock);
  }

  @Test
  @DisplayName("본인이 업로드한 유효한 임시 사진을 조회할 수 있다")
  void readStagedAttachment() throws IOException {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW_UTC.plusHours(24));

    mockReader();
    mockAttachment(attachment);
    mockContent();

    AttachmentContent result = service.getContent(ATTACHMENT_ID);

    // 반환된 사진 정보와 실제 데이터가 일치하는지 검사한다.
    assertEquals("photo.jpg", result.originalName());
    assertEquals("image/jpeg", result.contentType());
    assertEquals(CONTENT.length, result.sizeBytes());
    assertArrayEquals(CONTENT, result.content());

    verify(readAccess).requireStagedReadAllowed(CONTEXT, ASSIGNMENT_ID);

    verify(storage).open(STORAGE_KEY);
  }

  @Test
  @DisplayName("보고서 조회 권한이 있으면 연결된 사진을 조회할 수 있다")
  void readAttachedAttachment() throws IOException {

    ReportAttachment attachment = createAttachedAttachment();

    mockReader();
    mockAttachment(attachment);
    mockContent();

    AttachmentContent result = service.getContent(ATTACHMENT_ID);

    assertArrayEquals(CONTENT, result.content());

    // 연결된 사진은 보고서 조회 권한을 검사한다.
    verify(readAccess).requireReportReadAllowed(CONTEXT, ASSIGNMENT_ID, REPORT_ID);

    verify(readAccess, never()).requireStagedReadAllowed(any(ReadContext.class), anyLong());
  }

  @Test
  @DisplayName("잘못된 첨부파일 ID는 조회할 수 없다")
  void invalidAttachmentId() {

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.getContent(0L));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());

    verifyNoInteractions(readAccess, repository, storage);
  }

  @Test
  @DisplayName("인증되지 않은 사용자는 사진을 조회할 수 없다")
  void invalidReader() {

    when(readAccess.requireReader()).thenReturn(null);

    assertReadError(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(repository, storage);
  }

  @Test
  @DisplayName("존재하지 않는 첨부파일은 조회할 수 없다")
  void attachmentNotFound() {

    mockReader();

    when(repository.findByTenantIdAndId(TENANT_ID, ATTACHMENT_ID)).thenReturn(Optional.empty());

    assertReadError(ReportErrorCode.NOT_FOUND);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("다른 회사의 첨부파일은 현재 회사에서 조회할 수 없다")
  void crossTenantAttachment() {

    // 현재 사용자가 소속된 회사는 2번 회사이다.
    ReadContext otherTenant = new ReadContext(2L, USER_ID);

    when(readAccess.requireReader()).thenReturn(otherTenant);

    // 2번 회사에는 해당 첨부파일이 존재하지 않는다.
    when(repository.findByTenantIdAndId(2L, ATTACHMENT_ID)).thenReturn(Optional.empty());

    assertReadError(ReportErrorCode.NOT_FOUND);

    // 반드시 인증된 회사 ID로만 조회해야 한다.
    verify(repository).findByTenantIdAndId(2L, ATTACHMENT_ID);

    verify(repository, never()).findByTenantIdAndId(TENANT_ID, ATTACHMENT_ID);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("다른 사용자가 업로드한 임시 사진은 조회할 수 없다")
  void otherUsersStagedAttachment() {

    ReportAttachment attachment = createStagedAttachment(99L, NOW_UTC.plusHours(24));

    mockReader();
    mockAttachment(attachment);

    assertReadError(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("유효기간이 지난 임시 사진은 조회할 수 없다")
  void expiredAttachment() {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW_UTC.minusSeconds(1));

    mockReader();
    mockAttachment(attachment);

    assertReadError(ReportErrorCode.ATTACHMENT_CONFLICT);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("유효기간에 정확히 도달한 임시 사진은 만료된다")
  void expirationBoundary() {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW_UTC);

    mockReader();
    mockAttachment(attachment);

    assertReadError(ReportErrorCode.ATTACHMENT_CONFLICT);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("업무 배정 접근 권한이 없으면 임시 사진을 조회할 수 없다")
  void stagedReadForbidden() {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW_UTC.plusHours(24));

    mockReader();
    mockAttachment(attachment);

    doThrow(new BusinessException(ReportErrorCode.FORBIDDEN))
        .when(readAccess)
        .requireStagedReadAllowed(CONTEXT, ASSIGNMENT_ID);

    assertReadError(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("보고서 조회 권한이 없으면 연결된 사진을 조회할 수 없다")
  void attachedReadForbidden() {

    mockReader();
    mockAttachment(createAttachedAttachment());

    doThrow(new BusinessException(ReportErrorCode.FORBIDDEN))
        .when(readAccess)
        .requireReportReadAllowed(CONTEXT, ASSIGNMENT_ID, REPORT_ID);

    assertReadError(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("저장소에 접근할 수 없으면 저장소 오류를 반환한다")
  void storageFailure() throws IOException {

    mockReader();

    mockAttachment(createStagedAttachment(USER_ID, NOW_UTC.plusHours(24)));

    when(storage.open(STORAGE_KEY)).thenThrow(new IOException("Storage failure"));

    assertReadError(ReportErrorCode.STORAGE_UNAVAILABLE);
  }

  @Test
  @DisplayName("실제 사진 크기가 DB에 저장된 크기보다 작으면 조회를 거부한다")
  void shorterContent() throws IOException {

    mockReader();

    mockAttachment(createStagedAttachment(USER_ID, NOW_UTC.plusHours(24)));

    when(storage.open(STORAGE_KEY)).thenReturn(new ByteArrayInputStream(new byte[] {1, 2}));

    assertReadError(ReportErrorCode.STORAGE_UNAVAILABLE);
  }

  @Test
  @DisplayName("실제 사진 크기가 DB에 저장된 크기보다 크면 조회를 거부한다")
  void longerContent() throws IOException {

    mockReader();

    mockAttachment(createStagedAttachment(USER_ID, NOW_UTC.plusHours(24)));

    when(storage.open(STORAGE_KEY))
        .thenReturn(new ByteArrayInputStream(new byte[] {1, 2, 3, 4, 5, 6}));

    assertReadError(ReportErrorCode.STORAGE_UNAVAILABLE);
  }

  @Test
  @DisplayName("모든 접근 권한 검사가 완료된 후 실제 파일을 읽는다")
  void readExecutionOrder() throws IOException {

    mockReader();

    mockAttachment(createStagedAttachment(USER_ID, NOW_UTC.plusHours(24)));

    mockContent();

    service.getContent(ATTACHMENT_ID);

    InOrder order = inOrder(readAccess, repository, storage);

    // 인증된 사용자를 확인한다.
    order.verify(readAccess).requireReader();

    // 현재 회사에 소속된 첨부파일을 조회한다.
    order.verify(repository).findByTenantIdAndId(TENANT_ID, ATTACHMENT_ID);

    // 업무 배정 접근 권한을 확인한다.
    order.verify(readAccess).requireStagedReadAllowed(CONTEXT, ASSIGNMENT_ID);

    // 권한 확인이 완료된 후 실제 파일을 읽는다.
    order.verify(storage).open(STORAGE_KEY);
  }

  /** 정상적인 인증 사용자 정보를 설정한다. */
  private void mockReader() {

    when(readAccess.requireReader()).thenReturn(CONTEXT);
  }

  /** DB에서 첨부파일을 조회하는 동작을 재현한다. */
  private void mockAttachment(ReportAttachment attachment) {

    when(repository.findByTenantIdAndId(TENANT_ID, ATTACHMENT_ID))
        .thenReturn(Optional.of(attachment));
  }

  /** 실제 파일을 정상적으로 읽는 동작을 재현한다. */
  private void mockContent() throws IOException {

    when(storage.open(STORAGE_KEY)).thenReturn(new ByteArrayInputStream(CONTENT));
  }

  /** 테스트에 사용할 임시 첨부파일을 생성한다. */
  private ReportAttachment createStagedAttachment(Long uploadedBy, LocalDateTime expiresAt) {

    ReportAttachment attachment =
        ReportAttachment.createStaged(
            TENANT_ID,
            ASSIGNMENT_ID,
            uploadedBy,
            STORAGE_KEY,
            "photo.jpg",
            "image/jpeg",
            CONTENT.length,
            expiresAt);

    ReflectionTestUtils.setField(attachment, "id", ATTACHMENT_ID);

    return attachment;
  }

  /** 보고서에 연결된 테스트용 첨부파일을 생성한다. */
  private ReportAttachment createAttachedAttachment() {

    // 다른 직원이 작성한 보고서의 사진을
    // 권한 있는 검토자가 조회하는 상황을 재현한다.
    ReportAttachment attachment = createStagedAttachment(99L, NOW_UTC.plusHours(24));

    Report report = Report.create(TENANT_ID, ASSIGNMENT_ID, 1, 99L, "업무 완료 보고", NOW_UTC);

    ReflectionTestUtils.setField(report, "id", REPORT_ID);

    attachment.attachTo(report, NOW_UTC);

    return attachment;
  }

  /** 조회 실패 시 예상한 오류 코드인지 확인한다. */
  private void assertReadError(ReportErrorCode expectedError) {

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.getContent(ATTACHMENT_ID));

    assertEquals(expectedError, exception.getErrorCode());
  }
}
