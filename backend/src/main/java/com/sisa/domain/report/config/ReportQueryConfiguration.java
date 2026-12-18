package com.sisa.domain.report.config;

import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.repository.ReportRepository;
import com.sisa.domain.report.service.ReportQueryAccess;
import com.sisa.domain.report.service.ReportQueryService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 업무 보고서 조회 기능에 필요한 Spring Bean 설정. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.report.query", name = "enabled", havingValue = "true")
public class ReportQueryConfiguration {

  /** 업무 보고서 조회 서비스를 Spring Bean으로 등록한다. */
  @Bean
  public ReportQueryService reportQueryService(
      ReportRepository reportRepository,
      ReportAttachmentRepository attachmentRepository,
      ReportQueryAccess queryAccess) {

    // 실제 인증 및 업무 배정 권한 구현체를 연결한다.
    return new ReportQueryService(reportRepository, attachmentRepository, queryAccess);
  }
}
