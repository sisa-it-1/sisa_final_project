package com.sisa.domain.report.storage;

import java.io.IOException;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 업무 보고서 파일 저장소의 Spring 설정 클래스. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StorageProperties.class)
public class ReportStorageConfiguration {

  /** 저장 경로가 설정된 경우 로컬 파일 저장소를 등록한다. */
  @Bean
  @ConditionalOnProperty(prefix = "app.report.storage", name = "root")
  public FileStorage fileStorage(StorageProperties properties) throws IOException {

    // 비어 있는 저장 경로를 사용하지 않도록 검사한다.
    if (properties.root() == null || properties.root().isBlank()) {

      throw new IllegalArgumentException("Storage root must not be empty.");
    }

    // 설정된 경로를 사용하여 로컬 저장소를 생성한다.
    return new LocalFileStorage(Path.of(properties.root()));
  }
}
