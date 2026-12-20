package com.sisa.domain.report.config;

import com.sisa.domain.report.service.ReportQueryAccess;
import com.sisa.domain.report.service.ReportQueryService;
import com.sisa.domain.report.service.ReportTranslationService;
import com.sisa.domain.translation.ratelimit.TranslationRateLimiter;
import com.sisa.domain.translation.service.TranslationService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 업무 보고서 번역 기능의 Spring Bean 설정.
 *
 * <p>번역은 상세 조회 권한을 그대로 사용하므로, 보고서 조회 기능이 켜져 있을 때만 등록한다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.report.query", name = "enabled", havingValue = "true")
public class ReportTranslationConfiguration {

  /** 업무 보고서 번역 서비스를 Spring Bean으로 등록한다. */
  @Bean
  public ReportTranslationService reportTranslationService(
      ReportQueryService queryService,
      ReportQueryAccess queryAccess,
      TranslationService translationService,
      TranslationRateLimiter rateLimiter) {

    return new ReportTranslationService(queryService, queryAccess, translationService, rateLimiter);
  }
}
