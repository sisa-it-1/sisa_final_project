package com.sisa.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.sisa.domain.notification.dto.response.NotificationReadResponse;
import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.error.NotificationErrorCode;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NotificationCommandServiceTest {

  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 101L;
  private static final Long NOTIFICATION_ID = 901L;

  private NotificationRepository notificationRepository;
  private NotificationCommandService commandService;
  private AuthenticatedUser principal;

  @BeforeEach
  void setUp() {
    notificationRepository = mock(NotificationRepository.class);
    commandService = new NotificationCommandService(notificationRepository);

    principal =
        new AuthenticatedUser(
            USER_ID,
            "tester@example.com",
            "테스트 사용자",
            UserStatus.ACTIVE,
            TenantContext.tenant(TENANT_ID));
  }

  @Test
  @DisplayName("본인의 알림을 읽음 처리한다")
  void marksNotificationAsRead() {
    Notification notification = createNotification();

    when(notificationRepository.findByTenantIdAndRecipientUserIdAndId(
            TENANT_ID, USER_ID, NOTIFICATION_ID))
        .thenReturn(Optional.of(notification));

    NotificationReadResponse response = commandService.markAsRead(principal, NOTIFICATION_ID);

    assertThat(response.readAt()).isNotNull();
    assertThat(notification.getReadAt()).isNotNull();

    verify(notificationRepository)
        .findByTenantIdAndRecipientUserIdAndId(TENANT_ID, USER_ID, NOTIFICATION_ID);
  }

  @Test
  @DisplayName("이미 읽은 알림을 다시 요청해도 최초 읽음 시간이 유지된다")
  void preservesOriginalReadAt() {
    Notification notification = createNotification();

    when(notificationRepository.findByTenantIdAndRecipientUserIdAndId(
            TENANT_ID, USER_ID, NOTIFICATION_ID))
        .thenReturn(Optional.of(notification));

    NotificationReadResponse firstResponse = commandService.markAsRead(principal, NOTIFICATION_ID);

    NotificationReadResponse secondResponse = commandService.markAsRead(principal, NOTIFICATION_ID);

    assertThat(firstResponse.readAt()).isNotNull();
    assertThat(secondResponse.readAt()).isEqualTo(firstResponse.readAt());
  }

  @Test
  @DisplayName("다른 사용자의 알림은 읽음 처리할 수 없다")
  void rejectsOtherUsersNotification() {
    when(notificationRepository.findByTenantIdAndRecipientUserIdAndId(
            TENANT_ID, USER_ID, NOTIFICATION_ID))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> commandService.markAsRead(principal, NOTIFICATION_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_NOT_FOUND));
  }

  @Test
  @DisplayName("존재하지 않는 알림은 읽음 처리할 수 없다")
  void rejectsMissingNotification() {
    when(notificationRepository.findByTenantIdAndRecipientUserIdAndId(
            TENANT_ID, USER_ID, NOTIFICATION_ID))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> commandService.markAsRead(principal, NOTIFICATION_ID))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("인증 정보가 없으면 읽음 처리할 수 없다")
  void rejectsNullPrincipal() {
    assertThatThrownBy(() -> commandService.markAsRead(null, NOTIFICATION_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_NOT_FOUND));

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("잘못된 알림 ID를 거부한다")
  void rejectsInvalidNotificationId() {
    assertThatThrownBy(() -> commandService.markAsRead(principal, 0L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_NOT_FOUND));

    verifyNoInteractions(notificationRepository);
  }

  private Notification createNotification() {
    return Notification.create(
        TENANT_ID,
        USER_ID,
        301L,
        701L,
        NotificationEventType.REPORT_SUBMITTED,
        "REPORT:701:SUBMITTED",
        "보고서가 제출되었습니다.");
  }
}
