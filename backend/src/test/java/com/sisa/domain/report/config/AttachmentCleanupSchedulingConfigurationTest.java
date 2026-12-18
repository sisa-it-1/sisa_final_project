package com.sisa.domain.report.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sisa.domain.report.service.AttachmentCleanupJob;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

class AttachmentCleanupSchedulingConfigurationTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withUserConfiguration(AttachmentCleanupSchedulingConfiguration.class);

  @Test
  void schedulerIsDisabledByDefaultAndWhenExplicitlyDisabled() {

    AttachmentCleanupJob job = mock(AttachmentCleanupJob.class);

    var runner = contextRunner.withBean(AttachmentCleanupJob.class, () -> job);

    runner.run(
        context -> {
          assertThat(context.getStartupFailure()).isNull();

          assertThat(context.getBeansOfType(AttachmentCleanupSchedulingConfiguration.class))
              .isEmpty();

          assertThat(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class)).isEmpty();
        });

    runner
        .withPropertyValues("app.report.cleanup.enabled=false")
        .run(
            context -> {
              assertThat(context.getStartupFailure()).isNull();

              assertThat(context.getBeansOfType(AttachmentCleanupSchedulingConfiguration.class))
                  .isEmpty();

              assertThat(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class))
                  .isEmpty();
            });

    verifyNoInteractions(job);
  }

  @Test
  void enabledSchedulerActuallyInvokesCleanupJob() {

    AttachmentCleanupJob job = mock(AttachmentCleanupJob.class);

    CountDownLatch invoked = new CountDownLatch(1);

    doAnswer(
            invocation -> {
              invoked.countDown();

              return new AttachmentCleanupJob.CleanupResult(0, 0, 0, 0);
            })
        .when(job)
        .cleanupExpiredAttachments();

    contextRunner
        .withBean(AttachmentCleanupJob.class, () -> job)
        .withPropertyValues(
            "app.report.cleanup.enabled=true",
            "app.report.cleanup.initial-delay=PT0S",
            "app.report.cleanup.fixed-delay=PT1H")
        .run(
            context -> {
              assertThat(context.getStartupFailure()).isNull();

              assertThat(context.getBeansOfType(AttachmentCleanupSchedulingConfiguration.class))
                  .hasSize(1);

              assertThat(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class))
                  .hasSize(1);

              assertThat(invoked.await(10, TimeUnit.SECONDS))
                  .as("Enabled scheduler must invoke cleanup")
                  .isTrue();
            });
  }
}
