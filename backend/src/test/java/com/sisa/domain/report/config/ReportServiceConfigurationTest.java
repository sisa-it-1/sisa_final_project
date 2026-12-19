package com.sisa.domain.report.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.report.controller.AttachmentController;
import com.sisa.domain.report.controller.ReportQueryController;
import com.sisa.domain.report.controller.ReportReviewController;
import com.sisa.domain.report.controller.ReportSubmitController;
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
import com.sisa.domain.report.service.ReportQueryAccess;
import com.sisa.domain.report.service.ReportQueryService;
import com.sisa.domain.report.service.ReportReviewAccess;
import com.sisa.domain.report.service.ReportReviewService;
import com.sisa.domain.report.service.ReportService;
import com.sisa.domain.report.service.ReportSubmissionAccess;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.domain.report.storage.FileValidator;
import com.sisa.domain.report.storage.StorageProperties;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

/** 업무 보고 도메인의 조건부 Bean 등록 설정을 검증한다. */
class ReportServiceConfigurationTest {

  // 전체 서버 없이 보고 도메인의 Spring 설정만 실행한다.
  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withUserConfiguration(
              ReportServiceConfiguration.class,
              ReportQueryConfiguration.class,
              ReportSubmitController.class,
              ReportReviewController.class,
              ReportQueryController.class,
              AttachmentController.class);

  @Test
  @DisplayName("기본 설정에서는 보고 API를 활성화하지 않는다")
  void disablesReportApisByDefault() {

    contextRunner.run(
        context -> {
          assertNull(context.getStartupFailure());

          // 실제 권한 구현체가 준비되기 전에는 등록하지 않는다.
          assertFalse(context.containsBean("reportService"));
          assertFalse(context.containsBean("reportReviewService"));
          assertFalse(context.containsBean("reportQueryService"));
          assertFalse(context.containsBean("attachmentService"));
          assertFalse(context.containsBean("attachmentContentService"));
          assertFalse(context.containsBean("attachmentDeleteService"));
          assertFalse(context.containsBean("attachmentCleanupJob"));

          assertTrue(context.getBeansOfType(ReportSubmitController.class).isEmpty());
          assertTrue(context.getBeansOfType(ReportReviewController.class).isEmpty());
          assertTrue(context.getBeansOfType(ReportQueryController.class).isEmpty());
          assertTrue(context.getBeansOfType(AttachmentController.class).isEmpty());
        });
  }

  @Test
  @DisplayName("제출 기능을 활성화하면 제출 Service와 Controller를 등록한다")
  void enablesSubmitApi() {

    contextRunner
        .withPropertyValues("app.report.submit.enabled=true")
        .withBean(ReportRepository.class, () -> mock(ReportRepository.class))
        .withBean(ReportAttachmentRepository.class, () -> mock(ReportAttachmentRepository.class))
        .withBean(ReportSubmissionAccess.class, () -> mock(ReportSubmissionAccess.class))
        .withBean(TaskAssignmentRepository.class, () -> mock(TaskAssignmentRepository.class))
        .withBean(NotificationCreationService.class, () -> mock(NotificationCreationService.class))
        .run(
            context -> {
              assertNull(context.getStartupFailure());

              assertNotNull(context.getBean(ReportService.class));
              assertNotNull(context.getBean(ReportSubmitController.class));

              // 다른 기능은 활성화하지 않는다.
              assertFalse(context.containsBean("reportReviewService"));
              assertFalse(context.containsBean("reportQueryService"));
            });
  }

  @Test
  @DisplayName("검토 기능을 활성화하면 승인 및 반려 Bean을 등록한다")
  void enablesReviewApi() {

    contextRunner
        .withPropertyValues("app.report.review.enabled=true")
        .withBean(ReportRepository.class, () -> mock(ReportRepository.class))
        .withBean(ReportReviewAccess.class, () -> mock(ReportReviewAccess.class))
        .withBean(NotificationCreationService.class, () -> mock(NotificationCreationService.class))
        .run(
            context -> {
              assertNull(context.getStartupFailure());

              assertNotNull(context.getBean(ReportReviewService.class));
              assertNotNull(context.getBean(ReportReviewController.class));

              assertFalse(context.containsBean("reportService"));
            });
  }

  @Test
  @DisplayName("사진 기능을 활성화하면 사진 관리 Bean을 등록한다")
  void enablesAttachmentApi() {

    contextRunner
        .withPropertyValues("app.report.attachment.enabled=true")
        .withBean(ReportAttachmentRepository.class, () -> mock(ReportAttachmentRepository.class))
        .withBean(FileValidator.class, () -> mock(FileValidator.class))
        .withBean(FileStorage.class, () -> mock(FileStorage.class))
        .withBean(StorageProperties.class, () -> mock(StorageProperties.class))
        .withBean(AttachmentUploadAccess.class, () -> mock(AttachmentUploadAccess.class))
        .withBean(AttachmentReadAccess.class, () -> mock(AttachmentReadAccess.class))
        .withBean(AttachmentDeleteAccess.class, () -> mock(AttachmentDeleteAccess.class))
        .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
        .run(
            context -> {
              assertNull(context.getStartupFailure());

              assertNotNull(context.getBean(AttachmentService.class));
              assertNotNull(context.getBean(AttachmentContentService.class));
              assertNotNull(context.getBean(AttachmentDeleteService.class));
              assertNotNull(context.getBean(AttachmentController.class));

              // 만료 파일 정리는 별도 설정으로 관리한다.
              assertFalse(context.containsBean("attachmentCleanupJob"));
            });
  }

  @Test
  @DisplayName("만료 사진 정리 기능을 활성화하면 CleanupJob을 등록한다")
  void enablesAttachmentCleanup() {

    contextRunner
        .withPropertyValues("app.report.cleanup.enabled=true")
        .withBean(ReportAttachmentRepository.class, () -> mock(ReportAttachmentRepository.class))
        .withBean(FileStorage.class, () -> mock(FileStorage.class))
        .withBean(AttachmentCleanupAccess.class, () -> mock(AttachmentCleanupAccess.class))
        .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
        .run(
            context -> {
              assertNull(context.getStartupFailure());

              assertNotNull(context.getBean(AttachmentCleanupJob.class));

              assertFalse(context.containsBean("attachmentService"));
            });
  }

  @Test
  @DisplayName("조회 기능을 활성화하면 조회 Service와 Controller를 등록한다")
  void enablesQueryApi() {

    contextRunner
        .withPropertyValues("app.report.query.enabled=true")
        .withBean(ReportRepository.class, () -> mock(ReportRepository.class))
        .withBean(ReportAttachmentRepository.class, () -> mock(ReportAttachmentRepository.class))
        .withBean(ReportQueryAccess.class, () -> mock(ReportQueryAccess.class))
        .run(
            context -> {
              assertNull(context.getStartupFailure());

              assertNotNull(context.getBean(ReportQueryService.class));
              assertNotNull(context.getBean(ReportQueryController.class));
            });
  }

  @Test
  @DisplayName("제출 권한 구현체가 없으면 잘못된 활성화를 차단한다")
  void failsWithoutSubmissionAccess() {

    contextRunner
        .withPropertyValues("app.report.submit.enabled=true")
        .withBean(ReportRepository.class, () -> mock(ReportRepository.class))
        .withBean(ReportAttachmentRepository.class, () -> mock(ReportAttachmentRepository.class))
        .withBean(TaskAssignmentRepository.class, () -> mock(TaskAssignmentRepository.class))
        .withBean(NotificationCreationService.class, () -> mock(NotificationCreationService.class))
        .run(
            context -> {
              // 필수 권한 구현체가 없으면 서버 시작에 실패해야 한다.
              assertNotNull(context.getStartupFailure());
            });
  }
}
