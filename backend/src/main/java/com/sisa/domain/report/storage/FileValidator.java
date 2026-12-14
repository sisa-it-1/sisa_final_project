package com.sisa.domain.report.storage;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.global.error.BusinessException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/** 업무 보고서에 첨부하는 사진의 유효성을 검사한다. */
@Component
public class FileValidator {

  // 첨부파일 최대 용량: 5MiB
  // 설정 파일에서 가져온 최대 허용 용량
  private final int maxFileSize;

  /** 저장소 설정을 전달받는다. */
  public FileValidator(StorageProperties properties) {
    this.maxFileSize = Math.toIntExact(properties.maxFileSize().toBytes());
  }

  // 과도하게 큰 이미지의 디코딩으로 인한 메모리 사용을 제한한다.
  private static final int MAX_DIMENSION = 8192;
  private static final long MAX_PIXELS = 25_000_000L;

  /** 업로드된 사진을 검증하고 검증된 파일 데이터를 반환한다. */
  public ValidatedFile validate(MultipartFile file) {

    // 파일이 존재하지 않거나 내용이 비어 있는 경우 거부한다.
    if (file == null || file.isEmpty()) {
      throw new BusinessException(ReportErrorCode.FILE_INVALID);
    }

    // 최대 허용 파일 용량을 초과하는 경우 거부한다.
    if (file.getSize() > maxFileSize) {
      throw new BusinessException(ReportErrorCode.FILE_TOO_LARGE);
    }

    // 원본 파일명과 확장자를 검사한다.
    String originalName = file.getOriginalFilename();
    String expectedContentType = validateFileName(originalName);

    // 요청에 포함된 MIME 타입이 확장자와 일치하는지 검사한다.
    if (!expectedContentType.equalsIgnoreCase(file.getContentType())) {
      throw new BusinessException(ReportErrorCode.FILE_TYPE_UNSUPPORTED);
    }

    // 실제 파일 데이터를 제한된 크기만큼 읽는다.
    byte[] content = readFile(file);

    // 파일의 실제 이미지 형식과 디코딩 가능 여부를 검사한다.
    validateImage(content, expectedContentType);

    return new ValidatedFile(originalName, expectedContentType, content.length, content);
  }

  /** 원본 파일명을 검사하고 확장자에 해당하는 MIME 타입을 반환한다. */
  private String validateFileName(String originalName) {

    // 비정상적인 파일명 및 경로가 포함된 파일명을 거부한다.
    if (originalName == null
        || originalName.isBlank()
        || originalName.length() > 255
        || originalName.contains("/")
        || originalName.contains("\\")
        || originalName.chars().anyMatch(Character::isISOControl)) {

      throw new BusinessException(ReportErrorCode.FILE_INVALID);
    }

    String name = originalName.toLowerCase(Locale.ROOT);

    // JPEG 이미지 확장자 검사
    if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
      return "image/jpeg";
    }

    // PNG 이미지 확장자 검사
    if (name.endsWith(".png")) {
      return "image/png";
    }

    // 지원하지 않는 확장자는 거부한다.
    throw new BusinessException(ReportErrorCode.FILE_TYPE_UNSUPPORTED);
  }

  /** 실제 파일을 읽으며 최대 허용 용량을 다시 검사한다. */
  private byte[] readFile(MultipartFile file) {

    try (InputStream input = file.getInputStream()) {

      // 최대 용량보다 1바이트 더 읽어 초과 여부를 확인한다.
      byte[] content = input.readNBytes(maxFileSize + 1);

      if (content.length > maxFileSize) {
        throw new BusinessException(ReportErrorCode.FILE_TOO_LARGE);
      }

      if (content.length == 0) {
        throw new BusinessException(ReportErrorCode.FILE_INVALID);
      }

      return content;

    } catch (IOException e) {
      throw new BusinessException(ReportErrorCode.FILE_INVALID);
    }
  }

  /** 실제 이미지 형식과 이미지 크기 및 디코딩 가능 여부를 검사한다. */
  private void validateImage(byte[] content, String expectedContentType) {

    try (MemoryCacheImageInputStream input =
        new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {

      // 실제 파일 데이터를 기반으로 이미지 리더를 검색한다.
      Iterator<ImageReader> readers = ImageIO.getImageReaders(input);

      if (!readers.hasNext()) {
        throw new BusinessException(ReportErrorCode.FILE_INVALID);
      }

      ImageReader reader = readers.next();

      try {
        reader.setInput(input, true, true);

        // 실제 이미지 형식과 선언된 MIME 타입이 일치하는지 확인한다.
        String format = reader.getFormatName();

        boolean matches =
            ("image/jpeg".equals(expectedContentType)
                    && ("JPEG".equalsIgnoreCase(format) || "JPG".equalsIgnoreCase(format)))
                || ("image/png".equals(expectedContentType) && "PNG".equalsIgnoreCase(format));

        if (!matches) {
          throw new BusinessException(ReportErrorCode.FILE_TYPE_UNSUPPORTED);
        }

        // 전체 이미지를 디코딩하기 전에 해상도를 검사한다.
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);

        if (width <= 0
            || height <= 0
            || width > MAX_DIMENSION
            || height > MAX_DIMENSION
            || (long) width * height > MAX_PIXELS) {

          throw new BusinessException(ReportErrorCode.FILE_INVALID);
        }

        // 실제 이미지가 정상적으로 디코딩되는지 검사한다.
        BufferedImage image = reader.read(0);

        if (image == null) {
          throw new BusinessException(ReportErrorCode.FILE_INVALID);
        }

        image.flush();

      } finally {
        // 이미지 리더가 사용한 자원을 해제한다.
        reader.dispose();
      }

    } catch (IOException | IllegalArgumentException e) {
      throw new BusinessException(ReportErrorCode.FILE_INVALID);
    }
  }

  /** 검증이 완료된 파일 정보를 전달하는 내부 객체. */
  public record ValidatedFile(
      String originalName, String contentType, long sizeBytes, byte[] content) {}
}
