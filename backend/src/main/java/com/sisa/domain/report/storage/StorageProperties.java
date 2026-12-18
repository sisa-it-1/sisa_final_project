package com.sisa.domain.report.storage;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/** 업무 보고서 첨부파일 저장소의 설정 정보를 관리한다. */
@ConfigurationProperties(prefix = "app.report.storage")
public record StorageProperties(

    // 실제 파일을 저장할 서버 내부 경로
    String root,

    // 첨부파일 최대 허용 용량
    @DefaultValue("5MB") DataSize maxFileSize,

    // 임시 첨부파일의 유효기간
    @DefaultValue("24h") Duration stagedTtl) {

  /** 잘못된 저장소 설정을 방지한다. */
  public StorageProperties {

    // 현재 설계 기준에 따라 최대 5MiB까지 허용한다.
    if (maxFileSize == null
        || maxFileSize.toBytes() <= 0
        || maxFileSize.toBytes() > 5 * 1024 * 1024) {

      throw new IllegalArgumentException("Invalid maximum file size.");
    }

    // 임시 파일의 유효기간은 반드시 양수여야 한다.
    if (stagedTtl == null || stagedTtl.isZero() || stagedTtl.isNegative()) {

      throw new IllegalArgumentException("Invalid staged attachment TTL.");
    }
  }
}
