package com.sisa.domain.report.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.dto.response.AttachmentResponse;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportAttachmentStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.service.AttachmentUploadAccess.UploadContext;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.domain.report.storage.FileValidator;
import com.sisa.domain.report.storage.FileValidator.ValidatedFile;
import com.sisa.domain.report.storage.StorageProperties;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.util.unit.DataSize;

/** 업무 보고서 사진 업로드 서비스 테스트 (RPT-API-01). */
class AttachmentServiceTest {

  private ReportAttachmentRepository repository;
  private FileValidator validator;
  private FileStorage storage;
  private AttachmentUploadAccess uploadAccess;
  private TestTransactionManager transactionManager;
  private AttachmentService service;

  // 테스트에서 사용할 고정 시각
  private static final Instant NOW = Instant.parse("2026-12-14T01:00:00Z");

  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 10L;
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long ATTACHMENT_ID = 801L;

  private static final byte[] CONTENT = {1, 2, 3, 4, 5};

  private MockMultipartFile file;

  /** 각 테스트에 필요한 객체와 테스트 대역을 초기화한다. */
  @BeforeEach
  void setUp() {

    repository = mock(ReportAttachmentRepository.class);
    validator = mock(FileValidator.class);
    storage = mock(FileStorage.class);
    uploadAccess = mock(AttachmentUploadAccess.class);

    transactionManager = new TestTransactionManager();

    StorageProperties properties =
        new StorageProperties(null, DataSize.ofMegabytes(5), Duration.ofHours(24));

    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    service =
        new AttachmentService(
            repository, validator, storage, properties, uploadAccess, transactionManager, clock);

    file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", CONTENT);
  }

  @Test
  @DisplayName("사진 업로드가 성공하면 STAGED 첨부파일을 반환한다")
  void uploadSuccessfully() throws IOException {

    mockAllowedUpload();
    mockValidation();
    mockSave();

    AttachmentResponse response = service.upload(ASSIGNMENT_ID, file);

    // API 응답의 주요 정보를 검사한다.
    assertEquals("801", response.id());
    assertEquals("301", response.assignmentId());
    assertEquals(ReportAttachmentStatus.STAGED, response.status());

    assertEquals("photo.jpg", response.originalName());
    assertEquals("image/jpeg", response.contentType());
    assertEquals(CONTENT.length, response.sizeBytes());

    // 임시 파일의 유효기간은 업로드 시점부터 24시간이다.
    assertEquals(NOW.plus(Duration.ofHours(24)), response.expiresAt());

    assertTrue(transactionManager.committed);
    assertFalse(transactionManager.rolledBack);

    // DB 저장에 성공한 파일은 삭제하면 안 된다.
    verify(storage, never()).delete(anyString());
  }

  @Test
  @DisplayName("서버에서 생성한 UUID를 파일 저장 키로 사용한다")
  void generatedStorageKey() throws IOException {

    mockAllowedUpload();
    mockValidation();
    mockSave();

    service.upload(ASSIGNMENT_ID, file);

    ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);

    verify(storage)
        .store(
            keyCaptor.capture(),
            any(InputStream.class),
            eq((long) CONTENT.length),
            eq("image/jpeg"));

    String storageKey = keyCaptor.getValue();

    // 저장 키가 정상적인 UUID인지 검사한다.
    assertDoesNotThrow(() -> UUID.fromString(storageKey));

    ArgumentCaptor<ReportAttachment> attachmentCaptor =
        ArgumentCaptor.forClass(ReportAttachment.class);

    verify(repository).saveAndFlush(attachmentCaptor.capture());

    ReportAttachment attachment = attachmentCaptor.getValue();

    // 실제 파일 저장 키와 DB 저장 키가 동일해야 한다.
    assertEquals(storageKey, attachment.getStorageKey());

    assertEquals(TENANT_ID, attachment.getTenantId());
    assertEquals(USER_ID, attachment.getUploadedBy());
    assertEquals(ASSIGNMENT_ID, attachment.getAssignmentId());

    assertNull(attachment.getReportId());
  }

  @Test
  @DisplayName("잘못된 업무 배정 ID는 업로드를 거부한다")
  void invalidAssignmentId() {

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.upload(0L, file));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());

    verifyNoInteractions(uploadAccess, validator, storage, repository);
  }

  @Test
  @DisplayName("업로드 권한이 없으면 파일을 저장하지 않는다")
  void forbiddenUpload() {

    when(uploadAccess.requireUploadAllowed(ASSIGNMENT_ID))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.upload(ASSIGNMENT_ID, file));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(validator, storage, repository);
  }

  @Test
  @DisplayName("사진 유효성 검사에 실패하면 파일을 저장하지 않는다")
  void invalidFile() {

    mockAllowedUpload();

    when(validator.validate(file)).thenThrow(new BusinessException(ReportErrorCode.FILE_INVALID));

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.upload(ASSIGNMENT_ID, file));

    assertEquals(ReportErrorCode.FILE_INVALID, exception.getErrorCode());

    verifyNoInteractions(storage, repository);
  }

  @Test
  @DisplayName("실제 파일 저장에 실패하면 DB에 저장하지 않는다")
  void storageFailure() throws IOException {

    mockAllowedUpload();
    mockValidation();

    doThrow(new IOException("Storage failure"))
        .when(storage)
        .store(anyString(), any(InputStream.class), anyLong(), anyString());

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.upload(ASSIGNMENT_ID, file));

    assertEquals(ReportErrorCode.STORAGE_UNAVAILABLE, exception.getErrorCode());

    verifyNoInteractions(repository);

    verify(uploadAccess, never()).lockForUpload(anyLong());
  }

  @Test
  @DisplayName("파일 저장 후 업로드 권한을 상실하면 파일을 삭제한다")
  void permissionLostAfterStorage() throws IOException {

    mockAllowedUpload();
    mockValidation();

    when(uploadAccess.lockForUpload(ASSIGNMENT_ID))
        .thenThrow(new BusinessException(ReportErrorCode.FORBIDDEN));

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.upload(ASSIGNMENT_ID, file));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verify(storage).delete(anyString());
    verifyNoInteractions(repository);

    assertTrue(transactionManager.rolledBack);
  }

  @Test
  @DisplayName("업로드 도중 인증 컨텍스트가 변경되면 파일을 삭제한다")
  void changedUploadContext() throws IOException {

    mockAllowedUpload();
    mockValidation();

    UploadContext changedContext = new UploadContext(TENANT_ID, 99L, ASSIGNMENT_ID);

    when(uploadAccess.lockForUpload(ASSIGNMENT_ID)).thenReturn(changedContext);

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.upload(ASSIGNMENT_ID, file));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verify(storage).delete(anyString());
    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("DB 저장이 실패하고 롤백되면 실제 파일을 삭제한다")
  void databaseFailure() throws IOException {

    mockAllowedUpload();
    mockValidation();

    when(repository.saveAndFlush(any(ReportAttachment.class)))
        .thenThrow(new IllegalStateException("Database failure"));

    assertThrows(IllegalStateException.class, () -> service.upload(ASSIGNMENT_ID, file));

    assertTrue(transactionManager.rolledBack);

    ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);

    verify(storage).store(keyCaptor.capture(), any(InputStream.class), anyLong(), anyString());

    // 업로드한 파일과 동일한 저장 키로 삭제해야 한다.
    verify(storage).delete(keyCaptor.getValue());
  }

  @Test
  @DisplayName("DB 커밋 결과가 불명확하면 실제 파일을 보존한다")
  void unknownCommitResult() throws IOException {

    mockAllowedUpload();
    mockValidation();
    mockSave();

    // 커밋 결과가 불명확한 상황을 발생시킨다.
    transactionManager.failCommit = true;

    assertThrows(TransactionSystemException.class, () -> service.upload(ASSIGNMENT_ID, file));

    // DB에 정상 저장되었을 가능성이 있으므로 삭제하지 않는다.
    verify(storage, never()).delete(anyString());
  }

  @Test
  @DisplayName("보상 삭제가 실패해도 최초 DB 오류를 유지한다")
  void compensationFailure() throws IOException {

    mockAllowedUpload();
    mockValidation();

    IllegalStateException databaseError = new IllegalStateException("Database failure");

    when(repository.saveAndFlush(any(ReportAttachment.class))).thenThrow(databaseError);

    doThrow(new IOException("Delete failure")).when(storage).delete(anyString());

    IllegalStateException exception =
        assertThrows(IllegalStateException.class, () -> service.upload(ASSIGNMENT_ID, file));

    // 삭제 오류가 최초 DB 오류를 덮어쓰지 않아야 한다.
    assertSame(databaseError, exception);

    assertEquals(1, exception.getSuppressed().length);
  }

  @Test
  @DisplayName("권한 검사와 파일 저장 및 DB 저장 순서를 준수한다")
  void uploadExecutionOrder() throws IOException {

    mockAllowedUpload();
    mockValidation();
    mockSave();

    service.upload(ASSIGNMENT_ID, file);

    InOrder order = inOrder(uploadAccess, validator, storage, repository);

    // 최초 권한 검사
    order.verify(uploadAccess).requireUploadAllowed(ASSIGNMENT_ID);

    // 사진 유효성 검사
    order.verify(validator).validate(file);

    // 실제 파일 저장
    order.verify(storage).store(anyString(), any(InputStream.class), anyLong(), anyString());

    // DB 트랜잭션에서 업무 배정 잠금 및 권한 재검사
    order.verify(uploadAccess).lockForUpload(ASSIGNMENT_ID);

    // 첨부파일 메타데이터 저장
    order.verify(repository).saveAndFlush(any(ReportAttachment.class));
  }

  /** 정상적인 업로드 권한을 설정한다. */
  private void mockAllowedUpload() {

    UploadContext context = new UploadContext(TENANT_ID, USER_ID, ASSIGNMENT_ID);

    when(uploadAccess.requireUploadAllowed(ASSIGNMENT_ID)).thenReturn(context);

    when(uploadAccess.lockForUpload(ASSIGNMENT_ID)).thenReturn(context);
  }

  /** 정상적인 파일 검증 결과를 설정한다. */
  private void mockValidation() {

    ValidatedFile validatedFile =
        new ValidatedFile("photo.jpg", "image/jpeg", CONTENT.length, CONTENT);

    when(validator.validate(file)).thenReturn(validatedFile);
  }

  /** DB 저장 시 첨부파일 ID가 발급되는 동작을 재현한다. */
  private void mockSave() {

    when(repository.saveAndFlush(any(ReportAttachment.class)))
        .thenAnswer(
            invocation -> {
              ReportAttachment attachment = invocation.getArgument(0);

              ReflectionTestUtils.setField(attachment, "id", ATTACHMENT_ID);

              return attachment;
            });
  }

  /** 실제 DB 없이 Spring의 트랜잭션 종료 및 동기화 콜백을 검증하기 위한 테스트 전용 관리자. */
  private static class TestTransactionManager extends AbstractPlatformTransactionManager {

    private boolean committed;
    private boolean rolledBack;
    private boolean failCommit;

    @Override
    protected Object doGetTransaction() {

      return new Object();
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {

      // 테스트에서는 실제 DB 연결을 생성하지 않는다.
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {

      if (failCommit) {

        throw new TransactionSystemException("Unknown commit result");
      }

      committed = true;
    }

    @Override
    protected void doRollback(DefaultTransactionStatus status) {

      rolledBack = true;
    }
  }
}
