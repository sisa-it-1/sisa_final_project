package com.sisa.domain.report.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** 업무 보고 도메인에서 발생하는 오류 코드를 정의한다. */
@Getter
@RequiredArgsConstructor
public enum ReportErrorCode implements ErrorCode {

  // 첨부파일의 형식 또는 내용이 올바르지 않은 경우
  FILE_INVALID(HttpStatus.BAD_REQUEST, "RPT_FILE_INVALID", "The attachment file is invalid."),

  // 보고서 제출 또는 조회 권한이 없는 경우
  FORBIDDEN(
      HttpStatus.FORBIDDEN, "RPT_FORBIDDEN", "You do not have permission to access this resource."),

  // 보고서 또는 관련 대상이 존재하지 않는 경우
  NOT_FOUND(HttpStatus.NOT_FOUND, "RPT_NOT_FOUND", "The requested resource was not found."),

  // 보고서 또는 업무 배정의 상태와 버전이 일치하지 않는 경우
  STATE_CONFLICT(
      HttpStatus.CONFLICT, "RPT_STATE_CONFLICT", "The report or assignment state has changed."),

  // 첨부파일이 만료되었거나 이미 연결된 경우
  ATTACHMENT_CONFLICT(
      HttpStatus.CONFLICT,
      "RPT_ATTACHMENT_CONFLICT",
      "The attachment cannot be associated with this report."),

  // 첨부파일이 최대 허용 용량을 초과한 경우
  FILE_TOO_LARGE(
      HttpStatus.CONTENT_TOO_LARGE,
      "RPT_FILE_TOO_LARGE",
      "The attachment exceeds the maximum allowed size."),

  // 지원하지 않는 파일 형식인 경우
  FILE_TYPE_UNSUPPORTED(
      HttpStatus.UNSUPPORTED_MEDIA_TYPE,
      "RPT_FILE_TYPE_UNSUPPORTED",
      "The attachment file type is not supported."),

  // 파일 저장소를 정상적으로 사용할 수 없는 경우
  STORAGE_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "RPT_STORAGE_UNAVAILABLE",
      "File storage is temporarily unavailable.");

  // HTTP 응답 상태 코드
  private final HttpStatus status;

  // 프론트엔드에서 식별할 수 있는 오류 코드
  private final String code;

  // 오류에 대한 기본 설명
  private final String message;
}
