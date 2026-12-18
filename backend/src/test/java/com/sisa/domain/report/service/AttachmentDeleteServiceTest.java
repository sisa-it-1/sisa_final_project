package com.sisa.domain.report.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.service.AttachmentDeleteAccess.DeleteContext;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/** 업무 보고서 첨부파일 삭제 서비스 테스트 (RPT-API-03). */
class AttachmentDeleteServiceTest {

  private ReportAttachmentRepository repository;
  private FileStorage storage;
  private AttachmentDeleteAccess deleteAccess;
  private TestTransactionManager transactionManager;
  private AttachmentDeleteService service;

  // 테스트에서 사용할 회사, 사용자 및 업무 ID
  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 10L;
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long REPORT_ID = 701L;
  private static final Long ATTACHMENT_ID = 801L;

  private static final String STORAGE_KEY = "12345678-1234-1234-1234-123456789abc";

  // 테스트 기준 시각 (UTC)
  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 1, 0);

  private static final DeleteContext CONTEXT = new DeleteContext(TENANT_ID, USER_ID);

  /** 각 테스트 실행 전에 필요한 객체를 초기화한다. */
  @BeforeEach
  void setUp() {

    repository = mock(ReportAttachmentRepository.class);
    storage = mock(FileStorage.class);
    deleteAccess = mock(AttachmentDeleteAccess.class);

    transactionManager = new TestTransactionManager();

    service = new AttachmentDeleteService(repository, storage, deleteAccess, transactionManager);
  }

  @Test
  @DisplayName("본인이 업로드한 임시 첨부파일을 정상적으로 삭제한다")
  void deleteStagedAttachment() throws IOException {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW.plusHours(24));

    mockDeleter();
    mockAttachment(attachment);

    service.delete(ATTACHMENT_ID);

    // DB 메타데이터와 실제 파일이 모두 삭제되어야 한다.
    verify(repository).delete(attachment);
    verify(repository).flush();
    verify(storage).delete(STORAGE_KEY);

    assertTrue(transactionManager.committed);
    assertFalse(transactionManager.rolledBack);
  }

  @Test
  @DisplayName("유효기간이 지난 임시 첨부파일도 삭제할 수 있다")
  void deleteExpiredAttachment() throws IOException {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW.minusDays(1));

    mockDeleter();
    mockAttachment(attachment);

    service.delete(ATTACHMENT_ID);

    verify(repository).delete(attachment);
    verify(storage).delete(STORAGE_KEY);
  }

  @Test
  @DisplayName("잘못된 첨부파일 ID는 삭제할 수 없다")
  void invalidAttachmentId() {

    BusinessException exception = assertThrows(BusinessException.class, () -> service.delete(0L));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());

    verifyNoInteractions(deleteAccess, repository, storage);
  }

  @Test
  @DisplayName("유효하지 않은 인증 정보로 사진을 삭제할 수 없다")
  void invalidDeleter() {

    when(deleteAccess.requireDeleter()).thenReturn(null);

    assertDeleteError(ReportErrorCode.FORBIDDEN);

    verifyNoInteractions(repository, storage);
  }

  @Test
  @DisplayName("존재하지 않는 첨부파일은 삭제할 수 없다")
  void attachmentNotFound() {

    mockDeleter();

    when(repository.findAssignmentId(TENANT_ID, ATTACHMENT_ID)).thenReturn(Optional.empty());

    assertDeleteError(ReportErrorCode.NOT_FOUND);

    verify(repository, never()).delete(any(ReportAttachment.class));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("다른 회사의 첨부파일은 삭제할 수 없다")
  void crossTenantAttachment() {

    DeleteContext otherTenant = new DeleteContext(2L, USER_ID);

    when(deleteAccess.requireDeleter()).thenReturn(otherTenant);

    when(repository.findAssignmentId(2L, ATTACHMENT_ID)).thenReturn(Optional.empty());

    assertDeleteError(ReportErrorCode.NOT_FOUND);

    // 현재 인증된 회사 ID로만 조회해야 한다.
    verify(repository).findAssignmentId(2L, ATTACHMENT_ID);

    verify(repository, never()).findAssignmentId(TENANT_ID, ATTACHMENT_ID);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("업무 배정 접근 권한이 없으면 삭제할 수 없다")
  void assignmentAccessForbidden() {

    mockDeleter();

    mockAttachment(createStagedAttachment(USER_ID, NOW.plusHours(24)));

    doThrow(new BusinessException(ReportErrorCode.FORBIDDEN))
        .when(deleteAccess)
        .lockForDelete(CONTEXT, ASSIGNMENT_ID);

    assertDeleteError(ReportErrorCode.FORBIDDEN);

    verify(repository, never()).findForUpdateByTenantIdAndId(anyLong(), anyLong());

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("다른 사용자가 업로드한 임시 사진은 삭제할 수 없다")
  void otherUsersAttachment() {

    ReportAttachment attachment = createStagedAttachment(99L, NOW.plusHours(24));

    mockDeleter();
    mockAttachment(attachment);

    assertDeleteError(ReportErrorCode.FORBIDDEN);

    verify(repository, never()).delete(any(ReportAttachment.class));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("보고서에 이미 연결된 첨부파일은 삭제할 수 없다")
  void attachedAttachment() {

    ReportAttachment attachment = createAttachedAttachment();

    mockDeleter();
    mockAttachment(attachment);

    assertDeleteError(ReportErrorCode.ATTACHMENT_CONFLICT);

    verify(repository, never()).delete(any(ReportAttachment.class));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("잠금 조회 시 첨부파일이 사라졌으면 삭제를 중단한다")
  void attachmentDisappeared() {

    mockDeleter();

    when(repository.findAssignmentId(TENANT_ID, ATTACHMENT_ID))
        .thenReturn(Optional.of(ASSIGNMENT_ID));

    when(repository.findForUpdateByTenantIdAndId(TENANT_ID, ATTACHMENT_ID))
        .thenReturn(Optional.empty());

    assertDeleteError(ReportErrorCode.NOT_FOUND);

    verify(repository, never()).delete(any(ReportAttachment.class));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("잠금 전후의 업무 배정 정보가 다르면 삭제를 중단한다")
  void assignmentMismatch() {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW.plusHours(24));

    mockDeleter();
    mockAttachment(attachment);

    // 최초 조회된 배정 ID와 실제 첨부파일의 배정 ID가 다르다.
    when(repository.findAssignmentId(TENANT_ID, ATTACHMENT_ID)).thenReturn(Optional.of(999L));

    assertDeleteError(ReportErrorCode.ATTACHMENT_CONFLICT);

    verify(repository, never()).delete(any(ReportAttachment.class));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("DB 삭제에 실패하면 실제 사진을 보존한다")
  void databaseFailure() {

    mockDeleter();

    mockAttachment(createStagedAttachment(USER_ID, NOW.plusHours(24)));

    doThrow(new IllegalStateException("Database failure")).when(repository).flush();

    assertThrows(IllegalStateException.class, () -> service.delete(ATTACHMENT_ID));

    // DB 롤백 시 실제 파일은 삭제하면 안 된다.
    assertTrue(transactionManager.rolledBack);
    assertFalse(transactionManager.committed);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("DB 커밋 결과가 불명확하면 실제 사진을 보존한다")
  void unknownCommitResult() {

    mockDeleter();

    mockAttachment(createStagedAttachment(USER_ID, NOW.plusHours(24)));

    transactionManager.failCommit = true;

    assertThrows(TransactionSystemException.class, () -> service.delete(ATTACHMENT_ID));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("실제 사진 삭제에 실패하면 저장소 오류를 반환한다")
  void storageFailure() throws IOException {

    mockDeleter();

    mockAttachment(createStagedAttachment(USER_ID, NOW.plusHours(24)));

    doThrow(new IOException("Storage delete failure")).when(storage).delete(STORAGE_KEY);

    assertDeleteError(ReportErrorCode.STORAGE_UNAVAILABLE);

    // 실제 파일 삭제에 실패하더라도 DB 커밋은 이미 완료된 상태이다.
    assertTrue(transactionManager.committed);
    assertFalse(transactionManager.rolledBack);
  }

  @Test
  @DisplayName("업무 배정 잠금과 DB 커밋 이후 실제 파일을 삭제한다")
  void deleteExecutionOrder() throws IOException {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW.plusHours(24));

    mockDeleter();
    mockAttachment(attachment);

    // 실제 파일 삭제가 호출되는 시점에 DB 커밋이 끝났는지 검사한다.
    doAnswer(
            invocation -> {
              assertTrue(transactionManager.committed);
              assertFalse(transactionManager.rolledBack);

              return null;
            })
        .when(storage)
        .delete(STORAGE_KEY);

    service.delete(ATTACHMENT_ID);

    InOrder order = inOrder(deleteAccess, repository, storage);

    // 현재 인증 사용자 확인
    order.verify(deleteAccess).requireDeleter();

    // 업무 배정 ID 조회
    order.verify(repository).findAssignmentId(TENANT_ID, ATTACHMENT_ID);

    // Task 및 Assignment 잠금
    order.verify(deleteAccess).lockForDelete(CONTEXT, ASSIGNMENT_ID);

    // 첨부파일 잠금 조회
    order.verify(repository).findForUpdateByTenantIdAndId(TENANT_ID, ATTACHMENT_ID);

    // DB 메타데이터 삭제
    order.verify(repository).delete(attachment);

    order.verify(repository).flush();

    // DB 커밋 완료 이후 실제 사진 삭제
    order.verify(storage).delete(STORAGE_KEY);
  }

  /** 정상적인 인증 사용자 정보를 설정한다. */
  private void mockDeleter() {

    when(deleteAccess.requireDeleter()).thenReturn(CONTEXT);
  }

  /** 업무 배정 ID 조회 및 첨부파일 잠금 조회를 재현한다. */
  private void mockAttachment(ReportAttachment attachment) {

    when(repository.findAssignmentId(TENANT_ID, ATTACHMENT_ID))
        .thenReturn(Optional.of(ASSIGNMENT_ID));

    when(repository.findForUpdateByTenantIdAndId(TENANT_ID, ATTACHMENT_ID))
        .thenReturn(Optional.of(attachment));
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
            1024L,
            expiresAt);

    ReflectionTestUtils.setField(attachment, "id", ATTACHMENT_ID);

    return attachment;
  }

  /** 이미 보고서에 연결된 첨부파일을 생성한다. */
  private ReportAttachment createAttachedAttachment() {

    ReportAttachment attachment = createStagedAttachment(USER_ID, NOW.plusHours(24));

    Report report = Report.create(TENANT_ID, ASSIGNMENT_ID, 1, USER_ID, "업무 완료 보고", NOW);

    ReflectionTestUtils.setField(report, "id", REPORT_ID);

    attachment.attachTo(report, NOW);

    return attachment;
  }

  /** 삭제 실패 시 예상한 오류 코드인지 확인한다. */
  private void assertDeleteError(ReportErrorCode expectedError) {

    BusinessException exception =
        assertThrows(BusinessException.class, () -> service.delete(ATTACHMENT_ID));

    assertEquals(expectedError, exception.getErrorCode());
  }

  /** 실제 DB 없이 트랜잭션 커밋 및 롤백과 동기화 콜백을 검증하는 테스트 전용 관리자. */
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
