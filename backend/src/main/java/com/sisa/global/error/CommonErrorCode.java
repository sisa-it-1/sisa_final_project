package com.sisa.global.error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum CommonErrorCode implements ErrorCode {
  INVALID_REQUEST(HttpStatus.BAD_REQUEST, "COMMON_INVALID_REQUEST", "Invalid request."),

  VALIDATION_FAILED(
      HttpStatus.BAD_REQUEST, "COMMON_VALIDATION_FAILED", "Request validation failed."),

  MALFORMED_JSON(HttpStatus.BAD_REQUEST, "COMMON_MALFORMED_JSON", "Malformed JSON request."),

  RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "COMMON_RESOURCE_NOT_FOUND", "Resource not found."),

  METHOD_NOT_ALLOWED(
      HttpStatus.METHOD_NOT_ALLOWED, "COMMON_METHOD_NOT_ALLOWED", "HTTP method not allowed."),

  INTERNAL_SERVER_ERROR(
      HttpStatus.INTERNAL_SERVER_ERROR,
      "COMMON_INTERNAL_SERVER_ERROR",
      "An unexpected server error occurred.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
