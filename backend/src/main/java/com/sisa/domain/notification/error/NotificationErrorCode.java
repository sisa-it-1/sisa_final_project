package com.sisa.domain.notification.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum NotificationErrorCode implements ErrorCode {
  NTF_NOT_FOUND(HttpStatus.NOT_FOUND, "NTF_NOT_FOUND", "Notification not found."),
  NTF_INVALID_PAGE(HttpStatus.BAD_REQUEST, "NTF_INVALID_PAGE", "Invalid notification page filter.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
