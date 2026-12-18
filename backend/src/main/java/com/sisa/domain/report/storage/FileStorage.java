package com.sisa.domain.report.storage;

import java.io.IOException;
import java.io.InputStream;

/** 업무 보고서 첨부파일의 저장소 연동 계약. */
public interface FileStorage {

  /**
   * 지정된 저장 키로 파일을 저장한다.
   *
   * <p>입력 스트림의 종료는 호출자가 담당한다.
   */
  void store(String key, InputStream stream, long length, String contentType) throws IOException;

  /**
   * 저장된 파일의 내용을 읽는다.
   *
   * <p>반환된 입력 스트림은 호출자가 종료해야 한다.
   */
  InputStream open(String key) throws IOException;

  /** 지정된 저장 키에 해당하는 파일을 삭제한다. */
  void delete(String key) throws IOException;
}
