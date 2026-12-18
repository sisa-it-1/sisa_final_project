package com.sisa.domain.notification.entity;

import com.sisa.global.common.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Entity
@Table(name = "notifications")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification extends BaseTimeEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "recipient_user_id", nullable = false)
  private Long recipientUserId;

  @Column(name = "assignment_id", nullable = false)
  private Long assignmentId;

  @Column(name = "report_id")
  private Long reportId;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "event_type", nullable = false, length = 30)
  private NotificationEventType eventType;

  @Column(name = "event_key", nullable = false, length = 150)
  private String eventKey;

  @Column(name = "message", nullable = false, length = 500)
  private String message;

  @Column(name = "read_at")
  private LocalDateTime readAt;

  private Notification(
      Long tenantId,
      Long recipientUserId,
      Long assignmentId,
      Long reportId,
      NotificationEventType eventType,
      String eventKey,
      String message) {

    this.tenantId = Objects.requireNonNull(tenantId);
    this.recipientUserId = Objects.requireNonNull(recipientUserId);
    this.assignmentId = Objects.requireNonNull(assignmentId);
    this.eventType = Objects.requireNonNull(eventType);
    this.eventKey = Objects.requireNonNull(eventKey);
    this.message = Objects.requireNonNull(message);

    if (eventKey.isBlank()
        || eventKey.length() > 150
        || !eventKey.chars().allMatch(character -> character <= 0x7F)) {
      throw new IllegalArgumentException("Invalid notification event key.");
    }
    if (message.isBlank() || message.length() > 500) {
      throw new IllegalArgumentException("Invalid notification message.");
    }
    if (eventType == NotificationEventType.TASK_ASSIGNED && reportId != null) {
      throw new IllegalArgumentException("TASK_ASSIGNED must not have a report.");
    }
    if (eventType != NotificationEventType.TASK_ASSIGNED && reportId == null) {
      throw new IllegalArgumentException("Report is required for this event.");
    }

    this.reportId = reportId;
  }

  public static Notification create(
      Long tenantId,
      Long recipientUserId,
      Long assignmentId,
      Long reportId,
      NotificationEventType eventType,
      String eventKey,
      String message) {

    return new Notification(
        tenantId, recipientUserId, assignmentId, reportId, eventType, eventKey, message);
  }

  public void markAsRead(LocalDateTime readAt) {
    if (this.readAt != null) {
      return;
    }
    this.readAt = Objects.requireNonNull(readAt);
  }
}
