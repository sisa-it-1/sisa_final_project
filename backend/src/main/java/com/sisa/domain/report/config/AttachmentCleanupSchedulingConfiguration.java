package com.sisa.domain.report.config;

import com.sisa.domain.report.service.AttachmentCleanupJob;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** 설정이 활성화된 환경에서만 만료 첨부파일 정리 작업을 예약한다. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.report.cleanup", name = "enabled", havingValue = "true")
public class AttachmentCleanupSchedulingConfiguration {

  private final AttachmentCleanupJob cleanupJob;

  @Scheduled(
      initialDelayString = "${app.report.cleanup.initial-delay:PT1H}",
      fixedDelayString = "${app.report.cleanup.fixed-delay:PT1H}")
  public void cleanupExpiredAttachments() {

    cleanupJob.cleanupExpiredAttachments();
  }
}
