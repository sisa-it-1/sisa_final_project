package com.sisa.domain.report.storage;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.regex.Pattern;

/** 업무 보고서 첨부파일을 로컬 디렉터리에 저장한다. */
public class LocalFileStorage implements FileStorage {

  // 서버에서 생성한 UUID 형식의 저장 키만 허용한다.
  private static final Pattern STORAGE_KEY_PATTERN =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

  // 실제 첨부파일을 저장할 루트 디렉터리
  private final Path root;

  /** 저장소 디렉터리를 초기화한다. */
  public LocalFileStorage(Path root) throws IOException {

    Path directory = Objects.requireNonNull(root).toAbsolutePath().normalize();

    // 저장소 디렉터리가 존재하지 않으면 생성한다.
    Files.createDirectories(directory);

    this.root = directory.toRealPath();
  }

  /** 검증된 첨부파일을 로컬 저장소에 저장한다. */
  @Override
  public void store(String key, InputStream stream, long length, String contentType)
      throws IOException {

    Objects.requireNonNull(stream);

    // 비어 있는 파일은 저장할 수 없다.
    if (length <= 0) {
      throw new IllegalArgumentException("File length must be greater than zero.");
    }

    // 현재 허용하는 이미지 MIME 타입만 저장한다.
    if (!"image/jpeg".equals(contentType) && !"image/png".equals(contentType)) {
      throw new IllegalArgumentException("Unsupported content type.");
    }

    Path target = resolvePath(key);

    // 이번 요청에서 파일이 생성되었는지 기록한다.
    boolean created = false;

    try (OutputStream output =
        Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {

      // CREATE_NEW를 사용하여 기존 파일 덮어쓰기를 방지한다.
      created = true;

      byte[] buffer = new byte[8192];
      long remaining = length;

      // 전달받은 파일 크기만큼 데이터를 읽어서 저장한다.
      while (remaining > 0) {

        int read = stream.readNBytes(buffer, 0, (int) Math.min(buffer.length, remaining));

        // 실제 파일 크기가 전달받은 크기보다 작으면 실패 처리한다.
        if (read == 0) {
          throw new EOFException("File content is shorter than expected.");
        }

        output.write(buffer, 0, read);
        remaining -= read;
      }

      // 실제 파일 크기가 예상 크기보다 큰 경우도 거부한다.
      if (stream.read() != -1) {
        throw new IOException("File content is larger than expected.");
      }

    } catch (IOException | RuntimeException e) {

      // 저장 중 오류가 발생하면 불완전한 파일을 제거한다.
      // 기존에 존재하던 파일은 삭제하지 않는다.
      if (created) {
        try {
          Files.deleteIfExists(target);
        } catch (IOException cleanupError) {
          e.addSuppressed(cleanupError);
        }
      }

      throw e;
    }
  }

  /** 저장된 첨부파일을 읽기 위한 입력 스트림을 반환한다. */
  @Override
  public InputStream open(String key) throws IOException {

    Path target = resolvePath(key);

    // 심볼릭 링크를 통한 다른 파일 접근을 방지한다.
    return Files.newInputStream(target, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
  }

  /** 로컬 저장소에서 첨부파일을 삭제한다. */
  @Override
  public void delete(String key) throws IOException {

    Path target = resolvePath(key);

    // 이미 삭제된 파일에 대한 중복 삭제 요청도 허용한다.
    Files.deleteIfExists(target);
  }

  /** 저장 키를 검사하고 실제 파일 경로로 변환한다. */
  private Path resolvePath(String key) {

    // UUID 형식이 아닌 저장 키와 경로 이동 시도를 거부한다.
    if (key == null || !STORAGE_KEY_PATTERN.matcher(key).matches()) {

      throw new IllegalArgumentException("Invalid storage key.");
    }

    Path target = root.resolve(key).normalize();

    // 지정된 저장소 디렉터리 외부에 접근하지 못하도록 제한한다.
    if (!target.startsWith(root)) {
      throw new IllegalArgumentException("Invalid storage path.");
    }

    return target;
  }
}
