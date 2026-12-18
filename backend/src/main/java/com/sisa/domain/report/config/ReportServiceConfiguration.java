package com.sisa.domain.report.config;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.repository.ReportRepository;
import com.sisa.domain.report.service.AttachmentCleanupAccess;
import com.sisa.domain.report.service.AttachmentCleanupJob;
import com.sisa.domain.report.service.AttachmentContentService;
import com.sisa.domain.report.service.AttachmentDeleteAccess;
import com.sisa.domain.report.service.AttachmentDeleteService;
import com.sisa.domain.report.service.AttachmentReadAccess;
import com.sisa.domain.report.service.AttachmentService;
import com.sisa.domain.report.service.AttachmentUploadAccess;
import com.sisa.domain.report.service.ReportReviewAccess;
import com.sisa.domain.report.service.ReportReviewService;
import com.sisa.domain.report.service.ReportService;
import com.sisa.domain.report.service.ReportSubmissionAccess;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.domain.report.storage.FileValidator;
import com.sisa.domain.report.storage.StorageProperties;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/** 업무 보고 도메인의 Service Bean 등록 설정. */
@Configuration(proxyBeanMethods = false)
public class ReportServiceConfiguration {

  // 보고 도메인의 시간 처리는 UTC를 기준으로 통일한다.
  private static final Clock CLOCK = Clock.systemUTC();

  /** 보고서 제출 및 재제출 서비스를 등록한다. */
  @Bean
  @ConditionalOnProperty(prefix = "app.report.submit", name = "enabled", havingValue = "true")
  public ReportService reportService(
      ReportRepository reportRepository,
      ReportAttachmentRepository attachmentRepository,
      ReportSubmissionAccess submissionAccess,
      TaskAssignmentRepository taskAssignmentRepository,
      NotificationCreationService notificationCreationService) {

    // 보고서 저장, 첨부파일 연결 및 업무 상태 변경을 담당한다.
    return new ReportService(
        reportRepository,
        attachmentRepository,
        submissionAccess,
        CLOCK,
        taskAssignmentRepository,
        notificationCreationService);
  }

  /** 보고서 승인 및 반려 서비스를 등록한다. */
  @Bean
  @ConditionalOnProperty(prefix = "app.report.review", name = "enabled", havingValue = "true")
  public ReportReviewService reportReviewService(
      ReportRepository reportRepository,
      ReportReviewAccess reviewAccess,
      NotificationCreationService notificationCreationService) {

    // 보고서 검토 권한 및 업무 배정 상태 변경을 담당한다.
    return new ReportReviewService(
        reportRepository, reviewAccess, CLOCK, notificationCreationService);
  }

  /** 사진 업로드 서비스를 등록한다. */
  @Bean
  @ConditionalOnProperty(prefix = "app.report.attachment", name = "enabled", havingValue = "true")
  public AttachmentService attachmentService(
      ReportAttachmentRepository attachmentRepository,
      FileValidator fileValidator,
      FileStorage fileStorage,
      StorageProperties storageProperties,
      AttachmentUploadAccess uploadAccess,
      PlatformTransactionManager transactionManager) {

    // 사진 검증, 실제 파일 저장 및 DB 저장을 담당한다.
    return new AttachmentService(
        attachmentRepository,
        fileValidator,
        fileStorage,
        storageProperties,
        uploadAccess,
        transactionManager,
        CLOCK);
  }

  /** 사진 조회 서비스를 등록한다. */
  @Bean
  @ConditionalOnProperty(prefix = "app.report.attachment", name = "enabled", havingValue = "true")
  public AttachmentContentService attachmentContentService(
      ReportAttachmentRepository attachmentRepository,
      FileStorage fileStorage,
      AttachmentReadAccess readAccess) {

    // 접근 권한 검사 후 실제 사진 데이터를 반환한다.
    return new AttachmentContentService(attachmentRepository, fileStorage, readAccess, CLOCK);
  }

  /** 임시 사진 삭제 서비스를 등록한다. */
  @Bean
  @ConditionalOnProperty(prefix = "app.report.attachment", name = "enabled", havingValue = "true")
  public AttachmentDeleteService attachmentDeleteService(
      ReportAttachmentRepository attachmentRepository,
      FileStorage fileStorage,
      AttachmentDeleteAccess deleteAccess,
      PlatformTransactionManager transactionManager) {

    // DB 커밋 이후 실제 사진을 삭제한다.
    return new AttachmentDeleteService(
        attachmentRepository, fileStorage, deleteAccess, transactionManager);
  }

  /** 만료된 임시 사진 정리 작업을 등록한다. */
  @Bean
  @ConditionalOnProperty(prefix = "app.report.cleanup", name = "enabled", havingValue = "true")
  public AttachmentCleanupJob attachmentCleanupJob(
      ReportAttachmentRepository attachmentRepository,
      FileStorage fileStorage,
      AttachmentCleanupAccess cleanupAccess,
      PlatformTransactionManager transactionManager) {

    // 만료된 STAGED 첨부파일을 정리한다.
    return new AttachmentCleanupJob(
        attachmentRepository, fileStorage, cleanupAccess, transactionManager, CLOCK);
  }
}
