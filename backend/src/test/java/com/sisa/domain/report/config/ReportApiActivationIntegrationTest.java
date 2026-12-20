package com.sisa.domain.report.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.report.controller.AttachmentController;
import com.sisa.domain.report.controller.ReportQueryController;
import com.sisa.domain.report.controller.ReportReviewController;
import com.sisa.domain.report.controller.ReportSubmitController;
import com.sisa.domain.report.controller.ReportTranslationController;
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
import com.sisa.domain.report.service.ReportTranslationService;
import com.sisa.domain.report.storage.FileStorage;
import com.sisa.domain.report.storage.StorageProperties;
import com.sisa.support.container.TestcontainersConfiguration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 실제 보고 API의 활성화 및 Spring Bean 연동을 검증한다. */
@SpringBootTest(
    properties = {
      "app.report.submit.enabled=true",
      "app.report.review.enabled=true",
      "app.report.query.enabled=true",
      "app.report.attachment.enabled=true",
      "app.report.cleanup.enabled=false"
    })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReportApiActivationIntegrationTest {

  private static final Path STORAGE_ROOT = createStorageRoot();

  @Autowired private ApplicationContext context;

  @Autowired private Environment environment;

  @Autowired private StorageProperties storageProperties;

  @Autowired private FileStorage fileStorage;

  @Autowired
  @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping handlerMapping;

  @DynamicPropertySource
  static void configureStorage(DynamicPropertyRegistry registry) {

    registry.add("app.report.storage.root", STORAGE_ROOT::toString);
  }

  private static Path createStorageRoot() {

    try {
      return Files.createTempDirectory("report-activation-test-");
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @AfterAll
  static void removeStorageRoot() throws IOException {

    Files.deleteIfExists(STORAGE_ROOT);
  }

  @Test
  void registersRealReportComponents() {

    assertThat(context.getBeansOfType(ReportService.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportReviewService.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportQueryService.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportTranslationService.class)).hasSize(1);

    assertThat(context.getBeansOfType(AttachmentService.class)).hasSize(1);

    assertThat(context.getBeansOfType(AttachmentContentService.class)).hasSize(1);

    assertThat(context.getBeansOfType(AttachmentDeleteService.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportSubmitController.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportReviewController.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportQueryController.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportTranslationController.class)).hasSize(1);

    assertThat(context.getBeansOfType(AttachmentController.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportSubmissionAccess.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportReviewAccess.class)).hasSize(1);

    assertThat(context.getBeansOfType(ReportQueryAccess.class)).hasSize(1);

    assertThat(context.getBeansOfType(AttachmentUploadAccess.class)).hasSize(1);

    assertThat(context.getBeansOfType(AttachmentReadAccess.class)).hasSize(1);

    assertThat(context.getBeansOfType(AttachmentDeleteAccess.class)).hasSize(1);

    assertThat(AopUtils.isAopProxy(context.getBean(ReportSubmissionAccess.class))).isTrue();

    assertThat(AopUtils.isAopProxy(context.getBean(ReportReviewAccess.class))).isTrue();

    assertThat(context.getBeansOfType(AttachmentCleanupJob.class)).isEmpty();
  }

  @Test
  void registersAllReportEndpoints() {

    Set<String> routes = new HashSet<>();

    handlerMapping
        .getHandlerMethods()
        .forEach(
            (mapping, handler) -> {
              if (handler
                  .getBeanType()
                  .getPackageName()
                  .equals("com.sisa.domain.report.controller")) {

                for (String path : mapping.getPatternValues()) {

                  mapping
                      .getMethodsCondition()
                      .getMethods()
                      .forEach(method -> routes.add(method.name() + " " + path));
                }
              }
            });

    assertThat(routes)
        .containsExactlyInAnyOrder(
            "POST /api/assignments/{assignmentId}/attachments",
            "GET /api/attachments/{attachmentId}/content",
            "DELETE /api/attachments/{attachmentId}",
            "POST /api/assignments/{assignmentId}/reports",
            "GET /api/assignments/{assignmentId}/reports",
            "GET /api/reports/{reportId}",
            "GET /api/reports/review-queue",
            "POST /api/reports/{reportId}/approve",
            "POST /api/reports/{reportId}/reject",
            "POST /api/reports/{reportId}/translations");
  }

  @Test
  void usesConfiguredStorageAndLimits() throws IOException {

    assertThat(storageProperties.maxFileSize().toBytes()).isEqualTo(5L * 1024 * 1024);

    assertThat(storageProperties.stagedTtl()).isEqualTo(Duration.ofHours(24));

    assertThat(environment.getProperty("spring.servlet.multipart.max-file-size")).isEqualTo("6MB");

    assertThat(environment.getProperty("spring.servlet.multipart.max-request-size"))
        .isEqualTo("6MB");

    assertThat(Path.of(storageProperties.root())).isEqualTo(STORAGE_ROOT);

    String key = UUID.randomUUID().toString();

    byte[] content = new byte[] {1, 2, 3, 4};

    try {

      fileStorage.store(key, new ByteArrayInputStream(content), content.length, "image/png");

      assertThat(STORAGE_ROOT.resolve(key)).exists();

      try (var input = fileStorage.open(key)) {

        assertThat(input.readAllBytes()).containsExactly(content);
      }

    } finally {

      fileStorage.delete(key);
    }

    assertThat(STORAGE_ROOT.resolve(key)).doesNotExist();
  }
}
