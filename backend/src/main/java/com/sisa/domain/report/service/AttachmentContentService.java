package com.sisa.domain.report.service;

import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.service.AttachmentReadAccess.ReadContext;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;

/** 업무 보고서 첨부파일의 조회 기능을 담당한다 (RPT-API-02). */
@Slf4j
@RequiredArgsConstructor
public class AttachmentContentService {

  // 기존 업로드 정책에 따른 파일 크기의 상한선
  private static final long MAX_FILE_SIZE = 5 * 1024 * 1024;

  private final ReportAttachmentRepository attachmentRepository;
  private final FileStorage fileStorage;
  private final AttachmentReadAccess readAccess;
  private final Clock clock;

  /** 접근 권한을 검사하고 실제 첨부파일의 내용을 반환한다. */
  @Transactional(readOnly = true)
  public AttachmentContent getContent(Long attachmentId) {

    // 잘못된 첨부파일 ID는 조회할 수 없다.
    if (attachmentId == null || attachmentId <= 0) {

      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    // 현재 인증된 사용자 정보를 가져온다.
    ReadContext context = readAccess.requireReader();

    validateContext(context);

    // 반드시 현재 회사에 소속된 첨부파일만 조회한다.
    ReportAttachment attachment =
        attachmentRepository
            .findByTenantIdAndId(context.tenantId(), attachmentId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    // 첨부파일 상태에 따라 조회 권한을 검사한다.
    validateReadPermission(context, attachment);

    // 권한 검사가 완료된 경우에만 실제 파일을 읽는다.
    byte[] content = readContent(attachment);

    // 실제 저장 키는 사용자에게 반환하지 않는다.
    return new AttachmentContent(
        attachment.getOriginalName(), attachment.getContentType(), content.length, content);
  }

  /** 인증 컨텍스트의 기본 유효성을 검사한다. */
  private void validateContext(ReadContext context) {

    if (context == null
        || context.tenantId() == null
        || context.tenantId() <= 0
        || context.userId() == null
        || context.userId() <= 0) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }
  }

  /** 첨부파일 상태에 따라 조회 가능 여부를 검사한다. */
  private void validateReadPermission(ReadContext context, ReportAttachment attachment) {

    // 아직 보고서에 연결되지 않은 임시 첨부파일이다.
    if (attachment.isStaged()) {

      // 임시 파일은 업로드한 본인만 조회할 수 있다.
      if (!context.userId().equals(attachment.getUploadedBy())) {

        throw new BusinessException(ReportErrorCode.FORBIDDEN);
      }

      // 현재 업무 배정에 접근할 수 있는지 검사한다.
      readAccess.requireStagedReadAllowed(context, attachment.getAssignmentId());

      LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

      // 유효기간이 지난 임시 파일은 조회할 수 없다.
      if (attachment.getExpiresAt() == null || attachment.isExpired(now)) {

        throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
      }

      return;
    }

    // 보고서에 연결된 첨부파일이다.
    if (attachment.isAttached()) {

      // 연결된 보고서 ID가 존재해야 한다.
      if (attachment.getReportId() == null) {

        throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
      }

      // 작성자 또는 권한이 있는 검토자인지 검사한다.
      readAccess.requireReportReadAllowed(
          context, attachment.getAssignmentId(), attachment.getReportId());

      return;
    }

    // 지원하지 않는 첨부파일 상태는 조회를 거부한다.
    throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
  }

  /** 실제 저장소에서 첨부파일 데이터를 읽는다. */
  private byte[] readContent(ReportAttachment attachment) {

    long expectedSize = attachment.getSizeBytes();

    // DB에 비정상적인 파일 크기가 저장되어 있는지 검사한다.
    if (expectedSize <= 0 || expectedSize > MAX_FILE_SIZE) {

      throw new BusinessException(ReportErrorCode.STORAGE_UNAVAILABLE);
    }

    // 허용된 이미지 MIME 타입인지 다시 확인한다.
    String contentType = attachment.getContentType();

    if (!"image/jpeg".equals(contentType) && !"image/png".equals(contentType)) {

      throw new BusinessException(ReportErrorCode.STORAGE_UNAVAILABLE);
    }

    try (InputStream input = fileStorage.open(attachment.getStorageKey())) {

      // 예상 파일 크기보다 1바이트 더 읽어
      // 저장된 파일의 크기가 변경되었는지 확인한다.
      byte[] content = input.readNBytes((int) expectedSize + 1);

      if (content.length != expectedSize) {

        throw new IOException("Attachment content size does not match.");
      }

      return content;

    } catch (IOException | IllegalArgumentException e) {

      // 내부 저장 경로는 API 응답에 노출하지 않는다.
      log.error("Failed to read attachment. attachmentId={}", attachment.getId(), e);

      throw new BusinessException(ReportErrorCode.STORAGE_UNAVAILABLE);
    }
  }

  /** Controller에 전달할 첨부파일 조회 결과. */
  public record AttachmentContent(

      // 원본 파일명
      String originalName,

      // 이미지 MIME 타입
      String contentType,

      // 파일 크기
      long sizeBytes,

      // 실제 이미지 데이터
      byte[] content) {}
}
