package com.sisa.domain.report.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportAttachmentStatus;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.repository.ReportAttachmentRepository.CleanupCandidate;
import com.sisa.domain.report.service.AttachmentCleanupJob.CleanupResult;
import com.sisa.domain.report.storage.FileStorage;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/** 만료된 임시 첨부파일 정리 작업을 검증한다. */
class AttachmentCleanupJobTest {

  private ReportAttachmentRepository repository;
  private FileStorage storage;
  private AttachmentCleanupAccess cleanupAccess;
  private TestTransactionManager transactionManager;
  private AttachmentCleanupJob job;

  // 테스트에 사용할 고정 시각
  private static final Instant NOW = Instant.parse("2026-12-14T01:00:00Z");

  private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 10L;
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long ATTACHMENT_ID = 801L;
  private static final Long REPORT_ID = 701L;

  private static final String STORAGE_KEY = "12345678-1234-1234-1234-123456789abc";

  /** 테스트에 필요한 객체를 초기화한다. */
  @BeforeEach
  void setUp() {

    repository = mock(ReportAttachmentRepository.class);
    storage = mock(FileStorage.class);
    cleanupAccess = mock(AttachmentCleanupAccess.class);

    transactionManager = new TestTransactionManager();

    job =
        new AttachmentCleanupJob(
            repository,
            storage,
            cleanupAccess,
            transactionManager,
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  @DisplayName("만료된 임시 첨부파일을 정상적으로 정리한다")
  void cleanupExpiredAttachment() throws IOException {

    ReportAttachment attachment =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.minusHours(1));

    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    CleanupResult result = job.cleanupExpiredAttachments();

    assertEquals(1, result.scanned());
    assertEquals(1, result.deleted());
    assertEquals(0, result.skipped());
    assertEquals(0, result.failed());

    verify(repository).delete(attachment);
    verify(repository).flush();
    verify(storage).delete(STORAGE_KEY);

    assertEquals(1, transactionManager.commits);
  }

  @Test
  @DisplayName("정리할 첨부파일이 없으면 삭제 작업을 수행하지 않는다")
  void noExpiredAttachments() {

    mockCandidates();

    CleanupResult result = job.cleanupExpiredAttachments();

    assertEquals(0, result.scanned());
    assertEquals(0, result.deleted());
    assertEquals(0, result.skipped());
    assertEquals(0, result.failed());

    verifyNoInteractions(cleanupAccess, storage);

    assertEquals(0, transactionManager.commits);
  }

  @Test
  @DisplayName("한 번의 정리 작업에서 최대 100개만 조회한다")
  void limitedBatchSize() {

    mockCandidates();

    job.cleanupExpiredAttachments();

    // 만료된 STAGED 첨부파일만 제한된 개수로 조회한다.
    verify(repository)
        .findExpiredCandidates(ReportAttachmentStatus.STAGED, NOW_UTC, PageRequest.of(0, 100));
  }

  @Test
  @DisplayName("만료되지 않은 임시 첨부파일은 삭제하지 않는다")
  void preserveNotExpiredAttachment() {

    ReportAttachment attachment =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.plusHours(1));

    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    CleanupResult result = job.cleanupExpiredAttachments();

    assertSkipped(result);

    verify(repository, never()).delete(any(ReportAttachment.class));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("유효기간에 정확히 도달한 첨부파일은 정리한다")
  void expirationBoundary() throws IOException {

    ReportAttachment attachment = createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC);

    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    CleanupResult result = job.cleanupExpiredAttachments();

    assertEquals(1, result.deleted());

    verify(storage).delete(STORAGE_KEY);
  }

  @Test
  @DisplayName("보고서에 이미 연결된 첨부파일은 정리하지 않는다")
  void preserveAttachedAttachment() {

    ReportAttachment attachment = createAttachedAttachment();

    // 최초 정리 대상 조회 이후 보고서에 연결된 상황을 재현한다.
    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    CleanupResult result = job.cleanupExpiredAttachments();

    assertSkipped(result);

    verify(repository, never()).delete(any(ReportAttachment.class));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("이미 삭제된 첨부파일은 정리 대상에서 제외한다")
  void attachmentDisappeared() {

    mockCandidates(createCandidate(ATTACHMENT_ID));

    when(repository.findForUpdateByTenantIdAndId(TENANT_ID, ATTACHMENT_ID))
        .thenReturn(Optional.empty());

    CleanupResult result = job.cleanupExpiredAttachments();

    assertSkipped(result);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("업무 배정 정보가 변경된 첨부파일은 삭제하지 않는다")
  void assignmentMismatch() {

    ReportAttachment attachment =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.minusHours(1));

    // 최초 조회한 업무 배정과 실제 첨부파일의 배정이 다르다.
    ReflectionTestUtils.setField(attachment, "assignmentId", 999L);

    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    CleanupResult result = job.cleanupExpiredAttachments();

    assertSkipped(result);

    verify(repository, never()).delete(any(ReportAttachment.class));

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("DB 삭제에 실패하면 실제 첨부파일을 보존한다")
  void databaseFailure() {

    ReportAttachment attachment =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.minusHours(1));

    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    doThrow(new IllegalStateException("Database failure")).when(repository).flush();

    CleanupResult result = job.cleanupExpiredAttachments();

    assertEquals(1, result.failed());
    assertEquals(0, result.deleted());
    assertEquals(1, transactionManager.rollbacks);

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("DB 커밋 결과가 불명확하면 실제 첨부파일을 보존한다")
  void unknownCommitResult() {

    ReportAttachment attachment =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.minusHours(1));

    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    transactionManager.failCommit = true;

    CleanupResult result = job.cleanupExpiredAttachments();

    assertEquals(1, result.failed());
    assertEquals(0, result.deleted());

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("실제 파일 삭제에 실패하면 정리 실패로 기록한다")
  void storageFailure() throws IOException {

    ReportAttachment attachment =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.minusHours(1));

    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    doThrow(new IOException("Storage delete failure")).when(storage).delete(STORAGE_KEY);

    CleanupResult result = job.cleanupExpiredAttachments();

    assertEquals(1, result.failed());
    assertEquals(0, result.deleted());

    // DB 커밋은 이미 완료된 상태이다.
    assertEquals(1, transactionManager.commits);
  }

  @Test
  @DisplayName("하나의 파일 정리에 실패해도 다음 파일을 계속 처리한다")
  void continueAfterFailure() throws IOException {

    Long secondId = 802L;

    String secondKey = "12345678-1234-1234-1234-123456789abd";

    ReportAttachment first =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.minusHours(2));

    ReportAttachment second = createStagedAttachment(secondId, secondKey, NOW_UTC.minusHours(1));

    mockCandidates(createCandidate(ATTACHMENT_ID), createCandidate(secondId));

    mockAttachment(first);
    mockAttachment(second);

    // 첫 번째 파일의 실제 삭제만 실패하도록 설정한다.
    doThrow(new IOException("First file delete failure")).when(storage).delete(STORAGE_KEY);

    CleanupResult result = job.cleanupExpiredAttachments();

    assertEquals(2, result.scanned());
    assertEquals(1, result.deleted());
    assertEquals(0, result.skipped());
    assertEquals(1, result.failed());

    // 두 번째 파일은 정상적으로 정리되어야 한다.
    verify(storage).delete(secondKey);

    assertEquals(2, transactionManager.commits);
  }

  @Test
  @DisplayName("업무 배정 잠금에 실패하면 첨부파일을 삭제하지 않는다")
  void assignmentLockFailure() {

    mockCandidates(createCandidate(ATTACHMENT_ID));

    doThrow(new IllegalStateException("Assignment lock failure"))
        .when(cleanupAccess)
        .lockForCleanup(TENANT_ID, ASSIGNMENT_ID);

    CleanupResult result = job.cleanupExpiredAttachments();

    assertEquals(1, result.failed());
    assertEquals(1, transactionManager.rollbacks);

    verify(repository, never()).findForUpdateByTenantIdAndId(anyLong(), anyLong());

    verifyNoInteractions(storage);
  }

  @Test
  @DisplayName("DB 커밋 완료 이후에만 실제 첨부파일을 삭제한다")
  void cleanupExecutionOrder() throws IOException {

    ReportAttachment attachment =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.minusHours(1));

    mockCandidates(createCandidate(ATTACHMENT_ID));
    mockAttachment(attachment);

    // 실제 파일 삭제 시점에 DB 커밋이 완료되었는지 확인한다.
    doAnswer(
            invocation -> {
              assertEquals(1, transactionManager.commits);
              assertEquals(0, transactionManager.rollbacks);

              return null;
            })
        .when(storage)
        .delete(STORAGE_KEY);

    job.cleanupExpiredAttachments();

    InOrder order = inOrder(repository, cleanupAccess, storage);

    // 정리 대상 조회
    order
        .verify(repository)
        .findExpiredCandidates(ReportAttachmentStatus.STAGED, NOW_UTC, PageRequest.of(0, 100));

    // Task 및 Assignment 잠금
    order.verify(cleanupAccess).lockForCleanup(TENANT_ID, ASSIGNMENT_ID);

    // 첨부파일 잠금 조회
    order.verify(repository).findForUpdateByTenantIdAndId(TENANT_ID, ATTACHMENT_ID);

    // DB 메타데이터 삭제
    order.verify(repository).delete(attachment);

    order.verify(repository).flush();

    // DB 커밋 이후 실제 파일 삭제
    order.verify(storage).delete(STORAGE_KEY);
  }

  /** 정리 대상의 ID 정보를 생성한다. */
  private CleanupCandidate createCandidate(Long id) {

    CleanupCandidate candidate = mock(CleanupCandidate.class);

    when(candidate.getId()).thenReturn(id);

    when(candidate.getTenantId()).thenReturn(TENANT_ID);

    when(candidate.getAssignmentId()).thenReturn(ASSIGNMENT_ID);

    return candidate;
  }

  /** 만료 파일 후보를 조회하는 동작을 재현한다. */
  private void mockCandidates(CleanupCandidate... candidates) {

    when(repository.findExpiredCandidates(
            ReportAttachmentStatus.STAGED, NOW_UTC, PageRequest.of(0, 100)))
        .thenReturn(List.of(candidates));
  }

  /** 첨부파일 잠금 조회 동작을 재현한다. */
  private void mockAttachment(ReportAttachment attachment) {

    when(repository.findForUpdateByTenantIdAndId(attachment.getTenantId(), attachment.getId()))
        .thenReturn(Optional.of(attachment));
  }

  /** 테스트에 사용할 임시 첨부파일을 생성한다. */
  private ReportAttachment createStagedAttachment(
      Long id, String storageKey, LocalDateTime expiresAt) {

    ReportAttachment attachment =
        ReportAttachment.createStaged(
            TENANT_ID,
            ASSIGNMENT_ID,
            USER_ID,
            storageKey,
            "photo.jpg",
            "image/jpeg",
            1024L,
            expiresAt);

    ReflectionTestUtils.setField(attachment, "id", id);

    return attachment;
  }

  /** 보고서에 연결된 테스트용 첨부파일을 생성한다. */
  private ReportAttachment createAttachedAttachment() {

    ReportAttachment attachment =
        createStagedAttachment(ATTACHMENT_ID, STORAGE_KEY, NOW_UTC.plusHours(24));

    Report report = Report.create(TENANT_ID, ASSIGNMENT_ID, 1, USER_ID, "업무 완료 보고", NOW_UTC);

    ReflectionTestUtils.setField(report, "id", REPORT_ID);

    attachment.attachTo(report, NOW_UTC);

    return attachment;
  }

  /** 정리 대상에서 제외된 결과를 검증한다. */
  private void assertSkipped(CleanupResult result) {

    assertEquals(1, result.scanned());
    assertEquals(0, result.deleted());
    assertEquals(1, result.skipped());
    assertEquals(0, result.failed());
  }

  /** 실제 DB 없이 트랜잭션 종료 및 동기화 콜백을 검증하기 위한 테스트 전용 관리자. */
  private static class TestTransactionManager extends AbstractPlatformTransactionManager {

    private int commits;
    private int rollbacks;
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

      commits++;
    }

    @Override
    protected void doRollback(DefaultTransactionStatus status) {

      rollbacks++;
    }
  }
}
