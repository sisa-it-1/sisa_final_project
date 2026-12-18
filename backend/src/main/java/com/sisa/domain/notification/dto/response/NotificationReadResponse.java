package com.sisa.domain.notification.dto.response;

import com.sisa.domain.notification.entity.Notification;
import java.time.LocalDateTime;

/** 알림 읽음 처리 응답 DTO. */
public record NotificationReadResponse(Long id, LocalDateTime readAt) {

  public static NotificationReadResponse from(Notification notification) {
    return new NotificationReadResponse(notification.getId(), notification.getReadAt());
  }
}
