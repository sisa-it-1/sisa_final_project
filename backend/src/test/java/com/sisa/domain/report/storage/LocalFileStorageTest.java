package com.sisa.domain.report.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 로컬 첨부파일 저장소의 기능을 검증한다 (RPT-API-01~03). */
class LocalFileStorageTest {

  // 테스트 전용 임시 디렉터리
  // 테스트 종료 후 JUnit이 자동으로 정리한다.
  @TempDir Path tempDir;

  private LocalFileStorage storage;
  private String key;

  // 저장 및 조회에 사용할 테스트용 바이너리 데이터
  private static final byte[] CONTENT = {1, 2, 3, 4, 5};

  /** 각 테스트 실행 전에 독립적인 저장소를 생성한다. */
  @BeforeEach
  void setUp() throws IOException {

    storage = new LocalFileStorage(tempDir);
    key = UUID.randomUUID().toString();
  }

  @Test
  @DisplayName("첨부파일을 로컬 저장소에 정상적으로 저장한다")
  void storeSuccessfully() throws IOException {

    storeFile(key, CONTENT);

    // 실제 파일이 생성되었는지 확인한다.
    Path savedFile = tempDir.resolve(key);

    assertTrue(Files.exists(savedFile));

    // 저장된 파일의 내용이 원본과 일치하는지 확인한다.
    assertArrayEquals(CONTENT, Files.readAllBytes(savedFile));
  }

  @Test
  @DisplayName("저장된 첨부파일을 정상적으로 읽는다")
  void openSuccessfully() throws IOException {

    storeFile(key, CONTENT);

    try (InputStream input = storage.open(key)) {

      assertArrayEquals(CONTENT, input.readAllBytes());
    }
  }

  @Test
  @DisplayName("저장된 첨부파일을 정상적으로 삭제한다")
  void deleteSuccessfully() throws IOException {

    storeFile(key, CONTENT);

    storage.delete(key);

    assertFalse(Files.exists(tempDir.resolve(key)));
  }

  @Test
  @DisplayName("이미 삭제된 파일을 다시 삭제해도 오류가 발생하지 않는다")
  void deleteTwice() throws IOException {

    storeFile(key, CONTENT);

    storage.delete(key);
    storage.delete(key);

    assertFalse(Files.exists(tempDir.resolve(key)));
  }

  @Test
  @DisplayName("동일한 저장 키를 사용하여 기존 파일을 덮어쓸 수 없다")
  void preventOverwrite() throws IOException {

    storeFile(key, CONTENT);

    byte[] newContent = {6, 7, 8};

    assertThrows(FileAlreadyExistsException.class, () -> storeFile(key, newContent));

    // 저장 실패 이후에도 기존 파일이 유지되어야 한다.
    assertArrayEquals(CONTENT, Files.readAllBytes(tempDir.resolve(key)));
  }

  @Test
  @DisplayName("저장소 외부로 접근하는 경로를 거부한다")
  void preventPathTraversal() {

    String invalidKey = "../outside.jpg";

    assertThrows(IllegalArgumentException.class, () -> storeFile(invalidKey, CONTENT));

    assertThrows(IllegalArgumentException.class, () -> storage.open(invalidKey));

    assertThrows(IllegalArgumentException.class, () -> storage.delete(invalidKey));
  }

  @Test
  @DisplayName("UUID 형식이 아닌 저장 키를 거부한다")
  void invalidStorageKey() {

    assertThrows(IllegalArgumentException.class, () -> storeFile("photo.jpg", CONTENT));
  }

  @Test
  @DisplayName("실제 파일 크기가 예상보다 작으면 저장에 실패한다")
  void shorterContent() {

    assertThrows(
        IOException.class,
        () ->
            storage.store(
                key, new ByteArrayInputStream(CONTENT), CONTENT.length + 1, "image/jpeg"));

    // 저장 실패 시 불완전한 파일이 남아 있으면 안 된다.
    assertFalse(Files.exists(tempDir.resolve(key)));
  }

  @Test
  @DisplayName("실제 파일 크기가 예상보다 크면 저장에 실패한다")
  void longerContent() {

    assertThrows(
        IOException.class,
        () ->
            storage.store(
                key, new ByteArrayInputStream(CONTENT), CONTENT.length - 1, "image/jpeg"));

    assertFalse(Files.exists(tempDir.resolve(key)));
  }

  @Test
  @DisplayName("내용이 비어 있는 파일은 저장할 수 없다")
  void emptyContent() {

    assertThrows(IllegalArgumentException.class, () -> storeFile(key, new byte[0]));

    assertFalse(Files.exists(tempDir.resolve(key)));
  }

  @Test
  @DisplayName("지원하지 않는 MIME 타입의 파일은 저장할 수 없다")
  void unsupportedContentType() {

    assertThrows(
        IllegalArgumentException.class,
        () ->
            storage.store(
                key, new ByteArrayInputStream(CONTENT), CONTENT.length, "application/pdf"));

    assertFalse(Files.exists(tempDir.resolve(key)));
  }

  @Test
  @DisplayName("존재하지 않는 파일을 읽으면 오류가 발생한다")
  void fileNotFound() {

    assertThrows(IOException.class, () -> storage.open(key));
  }

  /** 여러 테스트에서 공통으로 사용하는 파일 저장 메서드. */
  private void storeFile(String storageKey, byte[] content) throws IOException {

    try (InputStream input = new ByteArrayInputStream(content)) {

      storage.store(storageKey, input, content.length, "image/jpeg");
    }
  }
}
