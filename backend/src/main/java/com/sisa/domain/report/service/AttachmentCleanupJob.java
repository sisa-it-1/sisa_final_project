package com.sisa.domain.report.service;

import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportAttachmentStatus;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.repository.ReportAttachmentRepository.CleanupCandidate;
import com.sisa.domain.report.storage.FileStorage;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 만료된 임시 첨부파일의 정리 작업을 담당한다. */
@Slf4j
public class AttachmentCleanupJob {

  // 한 번의 정리 작업에서 처리할 최대 첨부파일 개수
  private static final int BATCH_SIZE = 100;

  private final ReportAttachmentRepository attachmentRepository;
  private final FileStorage fileStorage;
  private final AttachmentCleanupAccess cleanupAccess;
  private final TransactionTemplate transactionTemplate;
  private final Clock clock;

  /** 만료 파일 정리에 필요한 의존성을 전달받는다. */
  public AttachmentCleanupJob(
      ReportAttachmentRepository attachmentRepository,
      FileStorage fileStorage,
      AttachmentCleanupAccess cleanupAccess,
      PlatformTransactionManager transactionManager,
      Clock clock) {

    this.attachmentRepository = attachmentRepository;
    this.fileStorage = fileStorage;
    this.cleanupAccess = cleanupAccess;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
    this.clock = clock;
  }

  /** 유효기간이 지난 임시 첨부파일을 정리한다. */
  public CleanupResult cleanupExpiredAttachments() {

    // 개별 첨부파일마다 독립적인 트랜잭션을 사용한다.
    if (TransactionSynchronizationManager.isActualTransactionActive()
        || TransactionSynchronizationManager.isSynchronizationActive()) {

      throw new IllegalStateException("Attachment cleanup must start outside a transaction.");
    }

    LocalDateTime now = currentTime();

    // 만료된 STAGED 첨부파일만 최대 100개 조회한다.
    List<CleanupCandidate> candidates =
        attachmentRepository.findExpiredCandidates(
            ReportAttachmentStatus.STAGED, now, PageRequest.of(0, BATCH_SIZE));

    int deleted = 0;
    int skipped = 0;
    int failed = 0;

    // 첨부파일을 하나씩 독립적으로 처리한다.
    for (CleanupCandidate candidate : candidates) {

      try {

        CleanupOutcome outcome = cleanupOne(candidate);

        switch (outcome) {
          case DELETED -> deleted++;
          case SKIPPED -> skipped++;
          case FAILED -> failed++;
        }

      } catch (RuntimeException e) {

        // 특정 파일의 정리 실패가 전체 작업을 중단하지 않도록 한다.
        failed++;

        log.error(
            "Failed to clean up attachment. " + "tenantId={}, attachmentId={}",
            candidate.getTenantId(),
            candidate.getId(),
            e);
      }
    }

    // 전체 정리 작업의 처리 결과를 기록한다.
    log.info(
        "Attachment cleanup completed. " + "scanned={}, deleted={}, skipped={}, failed={}",
        candidates.size(),
        deleted,
        skipped,
        failed);

    return new CleanupResult(candidates.size(), deleted, skipped, failed);
  }

  /** 개별 첨부파일을 잠금 조회하고 정리한다. */
  private CleanupOutcome cleanupOne(CleanupCandidate candidate) {

    // DB 트랜잭션의 최종 종료 상태를 기록한다.
    AtomicInteger completionStatus = new AtomicInteger(TransactionSynchronization.STATUS_UNKNOWN);

    String storageKey =
        transactionTemplate.execute(
            transactionStatus -> {

              // 실제 커밋 또는 롤백 여부를 확인한다.
              TransactionSynchronizationManager.registerSynchronization(
                  new TransactionSynchronization() {

                    @Override
                    public void afterCompletion(int status) {

                      completionStatus.set(status);
                    }
                  });

              // Task → Assignment 순서로 잠금을 획득한다.
              cleanupAccess.lockForCleanup(candidate.getTenantId(), candidate.getAssignmentId());

              // 첨부파일의 최신 상태를 잠금 조회한다.
              Optional<ReportAttachment> optionalAttachment =
                  attachmentRepository.findForUpdateByTenantIdAndId(
                      candidate.getTenantId(), candidate.getId());

              // 이미 삭제된 첨부파일은 정리하지 않는다.
              if (optionalAttachment.isEmpty()) {

                return null;
              }

              ReportAttachment attachment = optionalAttachment.get();

              // 최초 조회한 회사 및 업무 배정 정보와 일치해야 한다.
              if (!candidate.getTenantId().equals(attachment.getTenantId())
                  || !candidate.getAssignmentId().equals(attachment.getAssignmentId())) {

                return null;
              }

              // 보고서에 연결된 사진은 절대 삭제하지 않는다.
              if (!attachment.isStaged() || attachment.getReportId() != null) {

                return null;
              }

              // 잠금 획득 이후에도 실제로 만료된 상태인지 확인한다.
              if (!attachment.isExpired(currentTime())) {

                return null;
              }

              // DB 삭제 이후 실제 사진을 제거하기 위해 저장 키를 보관한다.
              String key = attachment.getStorageKey();

              attachmentRepository.delete(attachment);

              // DB 삭제 SQL을 실행한다.
              attachmentRepository.flush();

              return key;
            });

    // 커밋이 확인되지 않으면 실제 사진을 삭제하지 않는다.
    if (completionStatus.get() != TransactionSynchronization.STATUS_COMMITTED) {

      log.error(
          "Attachment cleanup transaction was not confirmed. "
              + "attachmentId={}, storageKey={}, completionStatus={}",
          candidate.getId(),
          storageKey,
          completionStatus.get());

      return CleanupOutcome.FAILED;
    }

    // 상태 변경 등으로 인해 정리 대상에서 제외된 경우
    if (storageKey == null) {

      return CleanupOutcome.SKIPPED;
    }

    // DB 커밋이 완료된 이후에만 실제 사진을 삭제한다.
    try {

      fileStorage.delete(storageKey);

      return CleanupOutcome.DELETED;

    } catch (IOException | RuntimeException e) {

      // 실제 파일 삭제 실패 시 고아 파일 정리에 필요한 정보를 기록한다.
      log.error(
          "Failed to delete expired attachment file. " + "attachmentId={}, storageKey={}",
          candidate.getId(),
          storageKey,
          e);

      return CleanupOutcome.FAILED;
    }
  }

  /** 현재 시각을 UTC 기준으로 반환한다. */
  private LocalDateTime currentTime() {

    return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
  }

  /** 개별 첨부파일의 정리 결과. */
  private enum CleanupOutcome {
    DELETED,
    SKIPPED,
    FAILED
  }

  /** 전체 만료 파일 정리 작업의 결과. */
  public record CleanupResult(

      // 정리 대상 조회 개수
      int scanned,

      // 정상적으로 정리된 개수
      int deleted,

      // 상태 변경 등으로 제외된 개수
      int skipped,

      // 정리 실패 개수
      int failed) {}
}
