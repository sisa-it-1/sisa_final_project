package com.sisa.domain.notification.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 알림 엔티티의 생성 및 읽음 상태 변경 테스트. */
class NotificationTest {

  private static final LocalDateTime READ_AT = LocalDateTime.of(2026, 12, 18, 10, 0);

  private Notification createNotification() {
    return Notification.create(
        1L,
        101L,
        301L,
        701L,
        NotificationEventType.REPORT_SUBMITTED,
        "REPORT:701:SUBMITTED",
        "보고서가 제출되었습니다.");
  }

  @Test
  @DisplayName("알림을 생성하면 초기 읽음 상태는 null이다")
  void createsNotification() {
    Notification notification = createNotification();

    assertEquals(1L, notification.getTenantId());
    assertEquals(101L, notification.getRecipientUserId());
    assertEquals(301L, notification.getAssignmentId());
    assertEquals(701L, notification.getReportId());
    assertEquals(NotificationEventType.REPORT_SUBMITTED, notification.getEventType());
    assertEquals("REPORT:701:SUBMITTED", notification.getEventKey());
    assertEquals("보고서가 제출되었습니다.", notification.getMessage());
    assertNull(notification.getReadAt());
  }

  @Test
  @DisplayName("업무 배정 알림은 reportId 없이 생성할 수 있다")
  void createsTaskAssignedNotification() {
    Notification notification =
        Notification.create(
            1L,
            101L,
            301L,
            null,
            NotificationEventType.TASK_ASSIGNED,
            "ASSIGNMENT:301:ASSIGNED",
            "새로운 업무가 배정되었습니다.");

    assertEquals(NotificationEventType.TASK_ASSIGNED, notification.getEventType());
    assertNull(notification.getReportId());
  }

  @Test
  @DisplayName("업무 배정 알림에 reportId를 지정할 수 없다")
  void rejectsReportIdForTaskAssigned() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            Notification.create(
                1L,
                101L,
                301L,
                701L,
                NotificationEventType.TASK_ASSIGNED,
                "ASSIGNMENT:301:ASSIGNED",
                "새로운 업무가 배정되었습니다."));
  }

  @Test
  @DisplayName("보고서 이벤트에는 reportId가 필요하다")
  void requiresReportIdForReportEvent() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            Notification.create(
                1L,
                101L,
                301L,
                null,
                NotificationEventType.REPORT_SUBMITTED,
                "REPORT:701:SUBMITTED",
                "보고서가 제출되었습니다."));
  }

  @Test
  @DisplayName("빈 이벤트 키를 사용할 수 없다")
  void rejectsBlankEventKey() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            Notification.create(
                1L,
                101L,
                301L,
                701L,
                NotificationEventType.REPORT_SUBMITTED,
                " ",
                "보고서가 제출되었습니다."));
  }

  @Test
  @DisplayName("빈 메시지를 사용할 수 없다")
  void rejectsBlankMessage() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            Notification.create(
                1L,
                101L,
                301L,
                701L,
                NotificationEventType.REPORT_SUBMITTED,
                "REPORT:701:SUBMITTED",
                " "));
  }

  @Test
  @DisplayName("알림을 읽음 처리할 수 있다")
  void marksNotificationAsRead() {
    Notification notification = createNotification();

    notification.markAsRead(READ_AT);

    assertEquals(READ_AT, notification.getReadAt());
  }

  @Test
  @DisplayName("이미 읽은 알림을 다시 읽어도 최초 읽음 시간이 유지된다")
  void preservesOriginalReadAt() {
    Notification notification = createNotification();

    notification.markAsRead(READ_AT);
    notification.markAsRead(READ_AT.plusHours(1));

    assertEquals(READ_AT, notification.getReadAt());
  }
}
