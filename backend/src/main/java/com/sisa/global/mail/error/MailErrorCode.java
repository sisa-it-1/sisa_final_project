package com.sisa.global.mail.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum MailErrorCode implements ErrorCode {
  MAIL_SEND_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "MAIL_SEND_FAILED", "Failed to send the email.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
