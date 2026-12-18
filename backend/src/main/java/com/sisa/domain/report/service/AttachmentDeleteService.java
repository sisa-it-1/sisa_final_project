package com.sisa.domain.report.service;

import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.service.AttachmentDeleteAccess.DeleteContext;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 업무 보고서 첨부파일 삭제 서비스 (RPT-API-03). */
@Slf4j
public class AttachmentDeleteService {

  private final ReportAttachmentRepository attachmentRepository;
  private final FileStorage fileStorage;
  private final AttachmentDeleteAccess deleteAccess;
  private final TransactionTemplate transactionTemplate;

  /** 첨부파일 삭제에 필요한 의존성을 전달받는다. */
  public AttachmentDeleteService(
      ReportAttachmentRepository attachmentRepository,
      FileStorage fileStorage,
      AttachmentDeleteAccess deleteAccess,
      PlatformTransactionManager transactionManager) {

    this.attachmentRepository = attachmentRepository;
    this.fileStorage = fileStorage;
    this.deleteAccess = deleteAccess;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  /** 임시 첨부파일의 정보를 삭제하고 실제 파일을 제거한다. */
  public void delete(Long attachmentId) {

    // 잘못된 첨부파일 ID는 삭제할 수 없다.
    if (attachmentId == null || attachmentId <= 0) {

      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    // 기존 트랜잭션에 참여하여 실제 파일을 먼저
    // 삭제하는 상황을 방지한다.
    if (TransactionSynchronizationManager.isActualTransactionActive()
        || TransactionSynchronizationManager.isSynchronizationActive()) {

      throw new IllegalStateException("Attachment deletion must start outside a transaction.");
    }

    // 현재 인증된 사용자의 정보를 조회한다.
    DeleteContext context = deleteAccess.requireDeleter();

    validateContext(context);

    // 실제 DB 커밋 결과를 확인하기 위한 변수.
    AtomicInteger completionStatus = new AtomicInteger(TransactionSynchronization.STATUS_UNKNOWN);

    // DB 트랜잭션 내부에서 첨부파일 정보를 삭제한다.
    String storageKey =
        transactionTemplate.execute(
            transactionStatus -> {

              // 트랜잭션의 최종 종료 상태를 기록한다.
              TransactionSynchronizationManager.registerSynchronization(
                  new TransactionSynchronization() {

                    @Override
                    public void afterCompletion(int status) {

                      completionStatus.set(status);
                    }
                  });

              // 현재 회사에 소속된 첨부파일의 배정 ID를 조회한다.
              Long assignmentId =
                  attachmentRepository
                      .findAssignmentId(context.tenantId(), attachmentId)
                      .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

              // Task → Assignment 순서로 잠금을 획득하고
              // 업무 배정 접근 권한을 다시 검사한다.
              deleteAccess.lockForDelete(context, assignmentId);

              // 첨부파일을 잠금 조회한다.
              ReportAttachment attachment =
                  attachmentRepository
                      .findForUpdateByTenantIdAndId(context.tenantId(), attachmentId)
                      .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

              // 잠금 획득 전후의 업무 배정 정보가 일치해야 한다.
              if (!assignmentId.equals(attachment.getAssignmentId())) {

                throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
              }

              // 첨부파일의 소유권 및 상태를 검사한다.
              validateDeletePermission(context, attachment);

              // DB 삭제 이후 실제 파일을 제거하기 위해
              // 저장 키를 미리 보관한다.
              String key = attachment.getStorageKey();

              // 첨부파일 메타데이터를 삭제한다.
              attachmentRepository.delete(attachment);

              // DB 삭제 SQL을 실행한다.
              attachmentRepository.flush();

              return key;
            });

    // 실제 DB 커밋이 확인된 경우에만 파일을 삭제한다.
    // 롤백되었거나 커밋 결과가 불명확하면 파일을 보존한다.
    if (completionStatus.get() != TransactionSynchronization.STATUS_COMMITTED
        || storageKey == null) {

      log.error(
          "Attachment deletion was not confirmed. " + "attachmentId={}, completionStatus={}",
          attachmentId,
          completionStatus.get());

      throw new BusinessException(ReportErrorCode.STORAGE_UNAVAILABLE);
    }

    // DB 커밋이 완료된 후 실제 파일을 삭제한다.
    deleteStoredFile(attachmentId, storageKey);
  }

  /** 인증 컨텍스트의 기본 유효성을 검사한다. */
  private void validateContext(DeleteContext context) {

    if (context == null
        || context.tenantId() == null
        || context.tenantId() <= 0
        || context.userId() == null
        || context.userId() <= 0) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }
  }

  /** 첨부파일 삭제 권한 및 상태를 검사한다. */
  private void validateDeletePermission(DeleteContext context, ReportAttachment attachment) {

    // 사진을 업로드한 본인만 삭제할 수 있다.
    if (!context.userId().equals(attachment.getUploadedBy())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    // 보고서에 이미 연결된 사진은 삭제할 수 없다.
    if (!attachment.isStaged() || attachment.getReportId() != null) {

      throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
    }

    // 만료된 STAGED 사진도 본인이 직접 삭제할 수 있다.
  }

  /** 실제 파일 저장소에서 첨부파일을 삭제한다. */
  private void deleteStoredFile(Long attachmentId, String storageKey) {

    try {

      fileStorage.delete(storageKey);

    } catch (IOException | RuntimeException e) {

      // DB에서 삭제되었지만 실제 파일이 남은 경우,
      // 고아 파일 정리 및 추후 재시도에 필요한 정보를 기록한다.
      log.error(
          "Failed to delete stored attachment. " + "attachmentId={}, storageKey={}",
          attachmentId,
          storageKey,
          e);

      throw new BusinessException(ReportErrorCode.STORAGE_UNAVAILABLE);
    }
  }
}
