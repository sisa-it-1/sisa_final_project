package com.sisa.domain.report.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.global.error.BusinessException;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

/** 업무 보고서 첨부파일 저장소 설정을 검증한다. */
class ReportStorageConfigurationTest {

  // 테스트 전용 임시 저장소 경로
  @TempDir Path tempDir;

  // 전체 서버를 실행하지 않고 저장소 관련 Spring 설정만 테스트한다.
  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withUserConfiguration(ReportStorageConfiguration.class, FileValidator.class);

  @Test
  @DisplayName("저장소의 기본 설정값이 정상적으로 적용된다")
  void defaultProperties() {

    contextRunner.run(
        context -> {
          assertNull(context.getStartupFailure());

          StorageProperties properties = context.getBean(StorageProperties.class);

          // 최대 용량은 5MiB, 임시 파일 유효기간은 24시간이다.
          assertEquals(DataSize.ofMegabytes(5), properties.maxFileSize());

          assertEquals(Duration.ofHours(24), properties.stagedTtl());
        });
  }

  @Test
  @DisplayName("저장 경로가 설정되지 않으면 파일 저장소를 생성하지 않는다")
  void storageDisabledWithoutRoot() {

    contextRunner.run(
        context -> {
          assertNull(context.getStartupFailure());

          assertFalse(context.containsBean("fileStorage"));
        });
  }

  @Test
  @DisplayName("저장 경로가 설정되면 로컬 파일 저장소를 생성한다")
  void createLocalFileStorage() {

    contextRunner
        .withPropertyValues("app.report.storage.root=" + tempDir)
        .run(
            context -> {
              assertNull(context.getStartupFailure());

              FileStorage storage = context.getBean(FileStorage.class);

              assertInstanceOf(LocalFileStorage.class, storage);
            });
  }

  @Test
  @DisplayName("사용자가 지정한 저장소 설정값이 적용된다")
  void customProperties() {

    contextRunner
        .withPropertyValues(
            "app.report.storage.max-file-size=3MB", "app.report.storage.staged-ttl=12h")
        .run(
            context -> {
              assertNull(context.getStartupFailure());

              StorageProperties properties = context.getBean(StorageProperties.class);

              assertEquals(DataSize.ofMegabytes(3), properties.maxFileSize());

              assertEquals(Duration.ofHours(12), properties.stagedTtl());
            });
  }

  @Test
  @DisplayName("최대 파일 용량을 0으로 설정할 수 없다")
  void zeroFileSize() {

    contextRunner
        .withPropertyValues("app.report.storage.max-file-size=0B")
        .run(context -> assertNotNull(context.getStartupFailure()));
  }

  @Test
  @DisplayName("최대 파일 용량을 5MiB보다 크게 설정할 수 없다")
  void oversizedFileSize() {

    contextRunner
        .withPropertyValues("app.report.storage.max-file-size=6MB")
        .run(context -> assertNotNull(context.getStartupFailure()));
  }

  @Test
  @DisplayName("임시 파일 유효기간을 0으로 설정할 수 없다")
  void zeroTtl() {

    contextRunner
        .withPropertyValues("app.report.storage.staged-ttl=0s")
        .run(context -> assertNotNull(context.getStartupFailure()));
  }

  @Test
  @DisplayName("비어 있는 저장 경로는 허용하지 않는다")
  void blankStorageRoot() {

    contextRunner
        .withPropertyValues("app.report.storage.root=")
        .run(context -> assertNotNull(context.getStartupFailure()));
  }

  @Test
  @DisplayName("파일 검증기는 설정된 최대 용량을 사용한다")
  void validatorUsesConfiguredLimit() {

    contextRunner
        .withPropertyValues("app.report.storage.max-file-size=1KB")
        .run(
            context -> {
              assertNull(context.getStartupFailure());

              FileValidator validator = context.getBean(FileValidator.class);

              // 설정된 최대 용량보다 큰 테스트 파일을 생성한다.
              MockMultipartFile file =
                  new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[1025]);

              BusinessException exception =
                  assertThrows(BusinessException.class, () -> validator.validate(file));

              assertEquals(ReportErrorCode.FILE_TOO_LARGE, exception.getErrorCode());
            });
  }
}
