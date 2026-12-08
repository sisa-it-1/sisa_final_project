package com.sisa.global.security;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum SecurityErrorCode implements ErrorCode {
  UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "SECURITY_UNAUTHORIZED", "Authentication is required."),

  ACCESS_DENIED(HttpStatus.FORBIDDEN, "SECURITY_ACCESS_DENIED", "Access is denied.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
