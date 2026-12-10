package com.sisa.domain.auth.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum AuthErrorCode implements ErrorCode {
  EMAIL_ALREADY_EXISTS(
      HttpStatus.CONFLICT, "AUTH_EMAIL_ALREADY_EXISTS", "The email address is already registered.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
