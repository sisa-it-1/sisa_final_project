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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

class NotificationCommandServiceTest {

  private final com.sisa.domain.organization.access.MembershipAccess membershipAccess =
      org.mockito.Mockito.mock(com.sisa.domain.organization.access.MembershipAccess.class);

  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 101L;
  private static final Long NOTIFICATION_ID = 901L;

  private NotificationRepository notificationRepository;
  private NotificationCommandService commandService;
  private AuthenticatedUser principal;

  @BeforeEach
  void setUp() {
    notificationRepository = mock(NotificationRepository.class);
    commandService = new NotificationCommandService(notificationRepository, membershipAccess);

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

    when(notificationRepository.findForUpdateByTenantIdAndRecipientUserIdAndId(
            TENANT_ID, USER_ID, NOTIFICATION_ID))
        .thenReturn(Optional.of(notification));

    NotificationReadResponse response = commandService.markAsRead(principal, NOTIFICATION_ID);

    assertThat(response.readAt()).isNotNull();
    assertThat(notification.getReadAt()).isNotNull();

    verify(notificationRepository)
        .findForUpdateByTenantIdAndRecipientUserIdAndId(TENANT_ID, USER_ID, NOTIFICATION_ID);
  }

  @Test
  @DisplayName("이미 읽은 알림을 다시 요청해도 최초 읽음 시간이 유지된다")
  void preservesOriginalReadAt() {
    Notification notification = createNotification();

    when(notificationRepository.findForUpdateByTenantIdAndRecipientUserIdAndId(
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
    when(notificationRepository.findForUpdateByTenantIdAndRecipientUserIdAndId(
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
    when(notificationRepository.findForUpdateByTenantIdAndRecipientUserIdAndId(
            TENANT_ID, USER_ID, NOTIFICATION_ID))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> commandService.markAsRead(principal, NOTIFICATION_ID))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("인증 정보가 없으면 읽음 처리할 수 없다")
  void rejectsNullPrincipal() {
    assertThatThrownBy(() -> commandService.markAsRead(null, NOTIFICATION_ID))
        .isInstanceOf(NullPointerException.class);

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

  @Test
  @DisplayName("通知IDのnullを拒否する")
  void rejectsNullNotificationId() {
    assertNotFound(principal, null);
    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("負の通知IDを拒否する")
  void rejectsNegativeNotificationId() {
    assertNotFound(principal, -1L);
    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("ACCOUNTスコープでの既読処理を拒否する")
  void rejectsAccountScope() {
    AuthenticatedUser account =
        new AuthenticatedUser(USER_ID, "tester@example.com", "テストユーザー", UserStatus.ACTIVE);

    assertThatThrownBy(() -> commandService.markAsRead(account, NOTIFICATION_ID))
        .isInstanceOf(AccessDeniedException.class);

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("選択中の会社IDを排他ロックの検索条件に使用する")
  void usesSelectedTenantForLockedLookup() {
    Long selectedTenantId = 99L;

    AuthenticatedUser otherTenant =
        new AuthenticatedUser(
            USER_ID,
            "tester@example.com",
            "テストユーザー",
            UserStatus.ACTIVE,
            TenantContext.tenant(selectedTenantId));

    when(notificationRepository.findForUpdateByTenantIdAndRecipientUserIdAndId(
            selectedTenantId, USER_ID, NOTIFICATION_ID))
        .thenReturn(Optional.empty());

    assertNotFound(otherTenant, NOTIFICATION_ID);

    verify(notificationRepository)
        .findForUpdateByTenantIdAndRecipientUserIdAndId(selectedTenantId, USER_ID, NOTIFICATION_ID);

    verifyNoMoreInteractions(notificationRepository);
  }

  @Test
  @DisplayName("認証済みユーザーIDを排他ロックの検索条件に使用する")
  void usesAuthenticatedRecipientForLockedLookup() {
    Long selectedUserId = 999L;

    AuthenticatedUser otherUser =
        new AuthenticatedUser(
            selectedUserId,
            "other@example.com",
            "別ユーザー",
            UserStatus.ACTIVE,
            TenantContext.tenant(TENANT_ID));

    when(notificationRepository.findForUpdateByTenantIdAndRecipientUserIdAndId(
            TENANT_ID, selectedUserId, NOTIFICATION_ID))
        .thenReturn(Optional.empty());

    assertNotFound(otherUser, NOTIFICATION_ID);

    verify(notificationRepository)
        .findForUpdateByTenantIdAndRecipientUserIdAndId(TENANT_ID, selectedUserId, NOTIFICATION_ID);

    verifyNoMoreInteractions(notificationRepository);
  }

  @Test
  @DisplayName("既読日時をUTCで記録する")
  void recordsReadAtInUtc() {
    Notification notification = createNotification();
    stubLockedNotification(notification);

    LocalDateTime before = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

    NotificationReadResponse response = commandService.markAsRead(principal, NOTIFICATION_ID);

    LocalDateTime after = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

    assertThat(response.readAt()).isNotNull();
    assertThat(response.readAt().isBefore(before)).isFalse();
    assertThat(response.readAt().isAfter(after)).isFalse();
    assertThat(response.readAt()).isEqualTo(notification.getReadAt());
  }

  @Test
  @DisplayName("既読日時をマイクロ秒精度で記録する")
  void recordsMicrosecondPrecision() {
    Notification notification = createNotification();
    stubLockedNotification(notification);

    NotificationReadResponse response = commandService.markAsRead(principal, NOTIFICATION_ID);

    assertThat(response.readAt()).isNotNull();

    assertThat(response.readAt()).isEqualTo(response.readAt().truncatedTo(ChronoUnit.MICROS));

    assertThat(response.readAt().getNano() % 1000).isZero();
  }

  @Test
  @DisplayName("永続化済みの既読日時を上書きしない")
  void preservesPreviouslyPersistedReadAt() {
    Notification notification = createNotification();

    LocalDateTime originalReadAt = LocalDateTime.of(2026, 1, 1, 12, 0, 0, 123456000);

    notification.markAsRead(originalReadAt);
    stubLockedNotification(notification);

    NotificationReadResponse response = commandService.markAsRead(principal, NOTIFICATION_ID);

    assertThat(response.readAt()).isEqualTo(originalReadAt);
    assertThat(notification.getReadAt()).isEqualTo(originalReadAt);

    verify(notificationRepository)
        .findForUpdateByTenantIdAndRecipientUserIdAndId(TENANT_ID, USER_ID, NOTIFICATION_ID);

    verifyNoMoreInteractions(notificationRepository);
  }

  @Test
  @DisplayName("排他ロックで取得した通知のIDと既読日時を返す")
  void returnsReadResponseFromLockedNotification() {
    Notification notification = createNotification();

    ReflectionTestUtils.setField(notification, "id", NOTIFICATION_ID);

    stubLockedNotification(notification);

    NotificationReadResponse response = commandService.markAsRead(principal, NOTIFICATION_ID);

    assertThat(response.id()).isEqualTo(NOTIFICATION_ID);
    assertThat(response.readAt()).isNotNull();
    assertThat(response.readAt()).isEqualTo(notification.getReadAt());

    verify(notificationRepository)
        .findForUpdateByTenantIdAndRecipientUserIdAndId(TENANT_ID, USER_ID, NOTIFICATION_ID);

    verifyNoMoreInteractions(notificationRepository);
  }

  private void stubLockedNotification(Notification notification) {
    when(notificationRepository.findForUpdateByTenantIdAndRecipientUserIdAndId(
            TENANT_ID, USER_ID, NOTIFICATION_ID))
        .thenReturn(Optional.of(notification));
  }

  private void assertNotFound(AuthenticatedUser actor, Long notificationId) {

    assertThatThrownBy(() -> commandService.markAsRead(actor, notificationId))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_NOT_FOUND));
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

  private com.sisa.global.security.AuthenticatedUser authzPrincipal() {
    return new com.sisa.global.security.AuthenticatedUser(
        10L,
        "notification@example.com",
        "Notification Test",
        com.sisa.domain.user.entity.UserStatus.ACTIVE,
        com.sisa.global.security.TenantContext.tenant(20L));
  }

  @Test
  void rejectsInactiveMembershipBeforeRepositoryAccess() {
    assertAuthorizationFailure(
        org.springframework.security.access.AccessDeniedException.class,
        new org.springframework.security.access.AccessDeniedException("Membership required"));
  }

  @Test
  void rejectsUnavailableTenantBeforeRepositoryAccess() {
    assertAuthorizationFailure(
        IllegalStateException.class, new IllegalStateException("Tenant unavailable"));
  }

  private void assertAuthorizationFailure(
      Class<? extends RuntimeException> type, RuntimeException failure) {

    org.mockito.Mockito.doThrow(failure).when(membershipAccess).requireTenant(10L, 20L);

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> commandService.markAsRead(authzPrincipal(), 30L))
        .isInstanceOf(type)
        .isSameAs(failure);

    org.mockito.Mockito.verify(membershipAccess).requireTenant(10L, 20L);

    org.mockito.Mockito.verifyNoInteractions(notificationRepository);
  }

  @Test
  void validatesMembershipBeforeRepositoryAccess() {

    var notification =
        com.sisa.domain.notification.entity.Notification.create(
            20L,
            10L,
            40L,
            null,
            com.sisa.domain.notification.entity.NotificationEventType.TASK_ASSIGNED,
            "TASK_ASSIGNED:40:0",
            "Notification test");

    org.mockito.Mockito.when(
            notificationRepository.findForUpdateByTenantIdAndRecipientUserIdAndId(20L, 10L, 30L))
        .thenReturn(java.util.Optional.of(notification));

    commandService.markAsRead(authzPrincipal(), 30L);

    org.mockito.InOrder order =
        org.mockito.Mockito.inOrder(membershipAccess, notificationRepository);

    order.verify(membershipAccess).requireTenant(10L, 20L);
    order
        .verify(notificationRepository)
        .findForUpdateByTenantIdAndRecipientUserIdAndId(20L, 10L, 30L);
  }
}
