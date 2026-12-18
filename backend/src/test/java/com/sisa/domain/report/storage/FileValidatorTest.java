package com.sisa.domain.report.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.global.error.BusinessException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;

/** 업무 보고서 사진 첨부 유효성 검사 테스트 (RPT-API-01). */
class FileValidatorTest {

  // 테스트에 사용할 저장소 설정을 직접 생성한다.
  private final FileValidator validator =
      new FileValidator(new StorageProperties(null, DataSize.ofMegabytes(5), Duration.ofHours(24)));

  // 최대 허용 파일 크기: 5MiB
  private static final int MAX_FILE_SIZE = 5 * 1024 * 1024;

  @Test
  @DisplayName("정상적인 JPEG 사진은 검증을 통과한다")
  void validJpeg() throws IOException {

    byte[] content = createImage("jpeg", 100, 100);

    MockMultipartFile file = createFile("photo.jpg", "image/jpeg", content);

    FileValidator.ValidatedFile result = validator.validate(file);

    // 검증 결과에 원본 파일 정보가 유지되는지 확인한다.
    assertEquals("photo.jpg", result.originalName());
    assertEquals("image/jpeg", result.contentType());
    assertEquals(content.length, result.sizeBytes());
    assertArrayEquals(content, result.content());
  }

  @Test
  @DisplayName("정상적인 PNG 사진은 검증을 통과한다")
  void validPng() throws IOException {

    byte[] content = createImage("png", 100, 100);

    MockMultipartFile file = createFile("photo.png", "image/png", content);

    FileValidator.ValidatedFile result = validator.validate(file);

    assertEquals("photo.png", result.originalName());
    assertEquals("image/png", result.contentType());
    assertEquals(content.length, result.sizeBytes());
    assertArrayEquals(content, result.content());
  }

  @Test
  @DisplayName("대문자 확장자의 JPEG 사진도 허용한다")
  void uppercaseExtension() throws IOException {

    MockMultipartFile file = createFile("PHOTO.JPG", "image/jpeg", createImage("jpeg", 100, 100));

    FileValidator.ValidatedFile result = validator.validate(file);

    assertEquals("PHOTO.JPG", result.originalName());
    assertEquals("image/jpeg", result.contentType());
  }

  @Test
  @DisplayName("파일이 존재하지 않으면 업로드를 거부한다")
  void missingFile() {

    BusinessException exception =
        assertThrows(BusinessException.class, () -> validator.validate(null));

    assertEquals(ReportErrorCode.FILE_INVALID, exception.getErrorCode());
  }

  @Test
  @DisplayName("내용이 비어 있는 파일은 업로드할 수 없다")
  void emptyFile() {

    MockMultipartFile file = createFile("photo.jpg", "image/jpeg", new byte[0]);

    assertValidationError(file, ReportErrorCode.FILE_INVALID);
  }

  @Test
  @DisplayName("최대 허용 용량을 초과한 파일은 업로드할 수 없다")
  void oversizedFile() {

    MockMultipartFile file = createFile("photo.jpg", "image/jpeg", new byte[MAX_FILE_SIZE + 1]);

    assertValidationError(file, ReportErrorCode.FILE_TOO_LARGE);
  }

  @Test
  @DisplayName("지원하지 않는 파일 확장자는 거부한다")
  void unsupportedExtension() {

    MockMultipartFile file = createFile("document.pdf", "application/pdf", new byte[] {1, 2, 3});

    assertValidationError(file, ReportErrorCode.FILE_TYPE_UNSUPPORTED);
  }

  @Test
  @DisplayName("확장자와 MIME 타입이 일치하지 않으면 거부한다")
  void contentTypeMismatch() throws IOException {

    MockMultipartFile file = createFile("photo.jpg", "image/png", createImage("png", 100, 100));

    assertValidationError(file, ReportErrorCode.FILE_TYPE_UNSUPPORTED);
  }

  @Test
  @DisplayName("실제 이미지 형식이 선언된 형식과 다르면 거부한다")
  void actualImageTypeMismatch() throws IOException {

    // 실제 PNG 데이터를 JPEG 파일로 위장한다.
    MockMultipartFile file = createFile("photo.jpg", "image/jpeg", createImage("png", 100, 100));

    assertValidationError(file, ReportErrorCode.FILE_TYPE_UNSUPPORTED);
  }

  @Test
  @DisplayName("이미지가 아닌 파일을 사진으로 위장하면 거부한다")
  void disguisedFile() {

    byte[] content = "This is not an image.".getBytes(StandardCharsets.UTF_8);

    MockMultipartFile file = createFile("fake.jpg", "image/jpeg", content);

    assertValidationError(file, ReportErrorCode.FILE_INVALID);
  }

  @Test
  @DisplayName("파일명에 경로 이동 문자가 포함되면 거부한다")
  void invalidFileName() throws IOException {

    MockMultipartFile file =
        createFile("../photo.jpg", "image/jpeg", createImage("jpeg", 100, 100));

    assertValidationError(file, ReportErrorCode.FILE_INVALID);
  }

  @Test
  @DisplayName("최대 허용 해상도를 초과하는 사진은 거부한다")
  void oversizedDimension() throws IOException {

    // 최대 가로 해상도인 8192픽셀을 초과한다.
    MockMultipartFile file = createFile("large.png", "image/png", createImage("png", 8193, 1));

    assertValidationError(file, ReportErrorCode.FILE_INVALID);
  }

  /** 테스트에 사용할 실제 이미지 데이터를 생성한다. */
  private byte[] createImage(String format, int width, int height) throws IOException {

    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

    try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {

      // 지정된 형식의 실제 이미지 파일 데이터를 생성한다.
      assertTrue(ImageIO.write(image, format, output));

      return output.toByteArray();

    } finally {
      image.flush();
    }
  }

  /** 테스트용 MultipartFile 객체를 생성한다. */
  private MockMultipartFile createFile(String fileName, String contentType, byte[] content) {

    return new MockMultipartFile("file", fileName, contentType, content);
  }

  /** 검증 실패 시 예상한 오류 코드가 발생하는지 확인한다. */
  private void assertValidationError(MockMultipartFile file, ReportErrorCode expectedError) {

    BusinessException exception =
        assertThrows(BusinessException.class, () -> validator.validate(file));

    assertEquals(expectedError, exception.getErrorCode());
  }
}
