package com.sisa.domain.notification.dto.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.entity.NotificationEventType;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

class NotificationResponseTest {

  private static final Long TENANT_ID = 101L;
  private static final Long USER_ID = 201L;
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long REPORT_ID = 401L;
  private static final Long NOTIFICATION_ID = 501L;

  private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 1, 1, 10, 0, 0, 123456000);

  private static final LocalDateTime READ_AT = CREATED_AT.plusMinutes(5);

  @Test
  @DisplayName("業務割当通知のレスポンス項目を正しく変換する")
  void mapsAssignmentSummary() {
    Notification notification = createNotification(NotificationEventType.TASK_ASSIGNED, null);

    NotificationSummary response = NotificationSummary.from(notification);

    assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
    assertThat(response.assignmentId()).isEqualTo(ASSIGNMENT_ID);
    assertThat(response.reportId()).isNull();
    assertThat(response.eventType()).isEqualTo(NotificationEventType.TASK_ASSIGNED);
    assertThat(response.message()).isEqualTo(notification.getMessage());
    assertThat(response.createdAt()).isEqualTo(CREATED_AT);
    assertThat(response.readAt()).isNull();
  }

  @Test
  @DisplayName("報告関連通知の報告IDとイベント種別を維持する")
  void mapsReportSummary() {
    for (NotificationEventType eventType :
        List.of(
            NotificationEventType.REPORT_SUBMITTED,
            NotificationEventType.REPORT_APPROVED,
            NotificationEventType.REPORT_REJECTED)) {

      Notification notification = createNotification(eventType, REPORT_ID);

      NotificationSummary response = NotificationSummary.from(notification);

      assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
      assertThat(response.assignmentId()).isEqualTo(ASSIGNMENT_ID);
      assertThat(response.reportId()).isEqualTo(REPORT_ID);
      assertThat(response.eventType()).isEqualTo(eventType);
      assertThat(response.message()).isEqualTo(notification.getMessage());
      assertThat(response.createdAt()).isEqualTo(CREATED_AT);
      assertThat(response.readAt()).isNull();
    }
  }

  @Test
  @DisplayName("既読通知の作成日時と既読日時を維持する")
  void mapsReadSummary() {
    Notification notification =
        createNotification(NotificationEventType.REPORT_APPROVED, REPORT_ID);

    notification.markAsRead(READ_AT);

    NotificationSummary response = NotificationSummary.from(notification);

    assertThat(response.createdAt()).isEqualTo(CREATED_AT);
    assertThat(response.readAt()).isEqualTo(READ_AT);
    assertThat(response.readAt().getNano()).isEqualTo(123456000);
  }

  @Test
  @DisplayName("既読レスポンスに通知IDと既読日時を設定する")
  void mapsReadResponse() {
    Notification notification = createNotification(NotificationEventType.TASK_ASSIGNED, null);

    notification.markAsRead(READ_AT);

    NotificationReadResponse response = NotificationReadResponse.from(notification);

    assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
    assertThat(response.readAt()).isEqualTo(READ_AT);
  }

  @Test
  @DisplayName("未読エンティティの既読日時はnullのまま変換する")
  void mapsUnreadReadResponse() {
    Notification notification = createNotification(NotificationEventType.TASK_ASSIGNED, null);

    NotificationReadResponse response = NotificationReadResponse.from(notification);

    assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
    assertThat(response.readAt()).isNull();
  }

  @Test
  @DisplayName("通知一覧のページング情報を正しく変換する")
  void mapsPageMetadata() {
    NotificationSummary item = createSummary();

    PageImpl<NotificationSummary> page = new PageImpl<>(List.of(item), PageRequest.of(2, 10), 31);

    NotificationPageResponse response = NotificationPageResponse.from(page);

    assertThat(response.items()).containsExactly(item);
    assertThat(response.page()).isEqualTo(2);
    assertThat(response.size()).isEqualTo(10);
    assertThat(response.totalElements()).isEqualTo(31);
    assertThat(response.totalPages()).isEqualTo(4);
  }

  @Test
  @DisplayName("空の通知一覧でもページング情報を維持する")
  void mapsEmptyPage() {
    PageImpl<NotificationSummary> page = new PageImpl<>(List.of(), PageRequest.of(0, 20), 0);

    NotificationPageResponse response = NotificationPageResponse.from(page);

    assertThat(response.items()).isEmpty();
    assertThat(response.page()).isZero();
    assertThat(response.size()).isEqualTo(20);
    assertThat(response.totalElements()).isZero();
    assertThat(response.totalPages()).isZero();
  }

  @Test
  @DisplayName("レスポンスの通知一覧を変更できない")
  void exposesImmutableItems() {
    NotificationSummary item = createSummary();

    NotificationPageResponse response = new NotificationPageResponse(List.of(item), 0, 20, 1, 1);

    assertThatThrownBy(() -> response.items().add(item))
        .isInstanceOf(UnsupportedOperationException.class);

    assertThatThrownBy(() -> response.items().clear())
        .isInstanceOf(UnsupportedOperationException.class);

    assertThat(response.items()).containsExactly(item);
  }

  @Test
  @DisplayName("元のリストの変更がレスポンスに影響しない")
  void defensivelyCopiesItems() {
    NotificationSummary item = createSummary();

    List<NotificationSummary> original = new ArrayList<>(List.of(item));

    NotificationPageResponse response = new NotificationPageResponse(original, 0, 20, 1, 1);

    original.clear();

    assertThat(original).isEmpty();
    assertThat(response.items()).containsExactly(item);
  }

  @Test
  @DisplayName("レスポンスDTOに内部識別子を含めない")
  void exposesOnlyPublicResponseFields() {
    assertThat(
            Arrays.stream(NotificationSummary.class.getRecordComponents())
                .map(component -> component.getName())
                .toList())
        .containsExactly(
            "id", "assignmentId", "reportId", "eventType", "message", "createdAt", "readAt");

    assertThat(
            Arrays.stream(NotificationReadResponse.class.getRecordComponents())
                .map(component -> component.getName())
                .toList())
        .containsExactly("id", "readAt");

    assertThat(
            Arrays.stream(NotificationPageResponse.class.getRecordComponents())
                .map(component -> component.getName())
                .toList())
        .containsExactly("items", "page", "size", "totalElements", "totalPages");
  }

  private NotificationSummary createSummary() {
    return NotificationSummary.from(createNotification(NotificationEventType.TASK_ASSIGNED, null));
  }

  private Notification createNotification(NotificationEventType eventType, Long reportId) {

    String eventKey =
        eventType == NotificationEventType.TASK_ASSIGNED
            ? "TASK_ASSIGNED:301:1"
            : eventType.name() + ":" + reportId;

    Notification notification =
        Notification.create(
            TENANT_ID, USER_ID, ASSIGNMENT_ID, reportId, eventType, eventKey, "通知レスポンステスト");

    ReflectionTestUtils.setField(notification, "id", NOTIFICATION_ID);

    ReflectionTestUtils.setField(notification, "createdAt", CREATED_AT);

    return notification;
  }
}
