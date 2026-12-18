package com.sisa.domain.notification.dto.response;

import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.entity.NotificationEventType;
import java.time.LocalDateTime;

/** 알림 목록 조회에 사용하는 응답 DTO. */
public record NotificationSummary(
    Long id,
    Long assignmentId,
    Long reportId,
    NotificationEventType eventType,
    String message,
    LocalDateTime createdAt,
    LocalDateTime readAt) {

  /** Notification Entity를 응답 DTO로 변환한다. */
  public static NotificationSummary from(Notification notification) {
    return new NotificationSummary(
        notification.getId(),
        notification.getAssignmentId(),
        notification.getReportId(),
        notification.getEventType(),
        notification.getMessage(),
        notification.getCreatedAt(),
        notification.getReadAt());
  }
}
