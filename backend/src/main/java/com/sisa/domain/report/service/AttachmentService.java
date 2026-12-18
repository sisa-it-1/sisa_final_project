package com.sisa.domain.report.service;

import com.sisa.domain.report.dto.response.AttachmentResponse;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.service.AttachmentUploadAccess.UploadContext;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.domain.report.storage.FileValidator;
import com.sisa.domain.report.storage.FileValidator.ValidatedFile;
import com.sisa.domain.report.storage.StorageProperties;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/** 업무 보고서의 사진 첨부파일 관리 서비스. */
@Slf4j
public class AttachmentService {

  private final ReportAttachmentRepository attachmentRepository;
  private final FileValidator fileValidator;
  private final FileStorage fileStorage;
  private final StorageProperties storageProperties;
  private final AttachmentUploadAccess uploadAccess;
  private final TransactionTemplate transactionTemplate;
  private final Clock clock;

  /** 첨부파일 관리에 필요한 의존성을 전달받는다. */
  public AttachmentService(
      ReportAttachmentRepository attachmentRepository,
      FileValidator fileValidator,
      FileStorage fileStorage,
      StorageProperties storageProperties,
      AttachmentUploadAccess uploadAccess,
      PlatformTransactionManager transactionManager,
      Clock clock) {

    this.attachmentRepository = attachmentRepository;
    this.fileValidator = fileValidator;
    this.fileStorage = fileStorage;
    this.storageProperties = storageProperties;
    this.uploadAccess = uploadAccess;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
    this.clock = clock;
  }

  /** 사진을 업로드하고 임시 첨부파일 정보를 반환한다 (RPT-API-01). */
  public AttachmentResponse upload(Long assignmentId, MultipartFile file) {

    // 올바른 업무 배정 ID인지 검사한다.
    if (assignmentId == null || assignmentId <= 0) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    // 파일 저장 작업이 기존 DB 트랜잭션에 포함되지 않도록 한다.
    if (TransactionSynchronizationManager.isActualTransactionActive()
        || TransactionSynchronizationManager.isSynchronizationActive()) {

      throw new IllegalStateException("Attachment upload must start outside a transaction.");
    }

    // 실제 파일 저장 전에 업로드 권한을 검사한다.
    UploadContext initialContext = uploadAccess.requireUploadAllowed(assignmentId);

    validateContext(initialContext, assignmentId);

    // 사진의 형식, 용량 및 실제 이미지 데이터를 검사한다.
    ValidatedFile validatedFile = fileValidator.validate(file);

    // 사용자가 입력한 파일명 대신 서버에서 저장 키를 생성한다.
    String storageKey = UUID.randomUUID().toString();

    // DB 트랜잭션을 시작하기 전에 실제 파일을 저장한다.
    storeFile(storageKey, validatedFile);

    // DB 저장 시도 여부와 트랜잭션 종료 상태를 기록한다.
    AtomicBoolean metadataAttempted = new AtomicBoolean(false);

    AtomicInteger completionStatus = new AtomicInteger(TransactionSynchronization.STATUS_UNKNOWN);

    try {

      // 짧은 DB 트랜잭션 안에서 메타데이터를 저장한다.
      return transactionTemplate.execute(
          transactionStatus -> {

            // 실제 커밋 또는 롤백 결과를 확인하기 위한 동기화 처리.
            TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {

                  @Override
                  public void afterCompletion(int status) {

                    completionStatus.set(status);
                  }
                });

            // Task → Assignment 순서로 잠금을 획득하고
            // 업로드 권한 및 업무 상태를 다시 검사한다.
            UploadContext lockedContext = uploadAccess.lockForUpload(assignmentId);

            validateContext(lockedContext, assignmentId);

            // 파일 저장 전후의 인증 컨텍스트가 동일해야 한다.
            if (!initialContext.equals(lockedContext)) {

              throw new BusinessException(ReportErrorCode.FORBIDDEN);
            }

            // DB 저장 시점부터 임시 파일의 유효기간을 계산한다.
            LocalDateTime expiresAt =
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
                    .plus(storageProperties.stagedTtl())
                    .truncatedTo(ChronoUnit.MICROS);

            // 최초 업로드 상태는 STAGED이다.
            ReportAttachment attachment =
                ReportAttachment.createStaged(
                    lockedContext.tenantId(),
                    lockedContext.assignmentId(),
                    lockedContext.userId(),
                    storageKey,
                    validatedFile.originalName(),
                    validatedFile.contentType(),
                    validatedFile.sizeBytes(),
                    expiresAt);

            metadataAttempted.set(true);

            // DB에 첨부파일 정보를 저장하고 ID를 발급받는다.
            ReportAttachment savedAttachment = attachmentRepository.saveAndFlush(attachment);

            // 내부 저장 키가 제외된 응답 DTO를 반환한다.
            return AttachmentResponse.from(savedAttachment);
          });

    } catch (RuntimeException e) {

      // DB 저장을 시도하지 않았거나 롤백이 확인된 경우
      // 실제 저장된 사진을 삭제한다.
      if (!metadataAttempted.get()
          || completionStatus.get() == TransactionSynchronization.STATUS_ROLLED_BACK) {

        compensateStoredFile(storageKey, e);

      } else {

        // 커밋되었거나 커밋 결과가 불명확한 경우
        // 정상 첨부파일의 손실을 방지하기 위해 삭제하지 않는다.
        log.error(
            "Attachment transaction requires reconciliation. "
                + "storageKey={}, completionStatus={}",
            storageKey,
            completionStatus.get(),
            e);
      }

      throw e;
    }
  }

  /** 인증 및 업무 배정 컨텍스트의 기본 유효성을 검사한다. */
  private void validateContext(UploadContext context, Long assignmentId) {

    if (context == null
        || context.tenantId() == null
        || context.tenantId() <= 0
        || context.userId() == null
        || context.userId() <= 0
        || !assignmentId.equals(context.assignmentId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }
  }

  /** 검증된 사진 데이터를 실제 파일 저장소에 저장한다. */
  private void storeFile(String storageKey, ValidatedFile file) {

    try (InputStream input = new ByteArrayInputStream(file.content())) {

      fileStorage.store(storageKey, input, file.sizeBytes(), file.contentType());

    } catch (IOException e) {

      // 내부 파일 경로 및 예외 정보는 사용자에게 노출하지 않는다.
      log.error("Failed to store attachment. storageKey={}", storageKey, e);

      throw new BusinessException(ReportErrorCode.STORAGE_UNAVAILABLE);
    }
  }

  /** DB 저장 실패 시 실제 파일을 삭제하여 보상한다. */
  private void compensateStoredFile(String storageKey, RuntimeException originalError) {

    try {

      fileStorage.delete(storageKey);

    } catch (IOException | RuntimeException cleanupError) {

      // 파일 삭제 실패가 최초 오류를 덮어쓰지 않도록 한다.
      originalError.addSuppressed(cleanupError);

      // 추후 고아 파일 정리 및 재시도에 필요한 정보를 기록한다.
      log.error("Failed to compensate attachment storage. storageKey={}", storageKey, cleanupError);
    }
  }
}
