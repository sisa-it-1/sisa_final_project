package com.sisa.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.sisa.domain.notification.dto.response.NotificationPageResponse;
import com.sisa.domain.notification.dto.response.NotificationSummary;
import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.error.NotificationErrorCode;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

class NotificationQueryServiceTest {

  private final com.sisa.domain.organization.access.MembershipAccess membershipAccess =
      org.mockito.Mockito.mock(com.sisa.domain.organization.access.MembershipAccess.class);

  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 101L;

  private NotificationRepository notificationRepository;
  private NotificationQueryService queryService;
  private AuthenticatedUser principal;

  @BeforeEach
  void setUp() {
    notificationRepository = mock(NotificationRepository.class);
    queryService = new NotificationQueryService(notificationRepository, membershipAccess);

    principal =
        new AuthenticatedUser(
            USER_ID,
            "tester@example.com",
            "테스트 사용자",
            UserStatus.ACTIVE,
            TenantContext.tenant(TENANT_ID));
  }

  @Test
  @DisplayName("현재 사용자의 알림을 페이지 단위로 조회한다")
  void getsNotifications() {
    Notification notification = createNotification();
    PageRequest pageable = PageRequest.of(0, 20);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(notification), pageable, 1));

    NotificationPageResponse response = queryService.getNotifications(principal, false, 0, 20);

    assertThat(response.items()).hasSize(1);
    assertThat(response.items().get(0).assignmentId()).isEqualTo(301L);
    assertThat(response.items().get(0).reportId()).isEqualTo(701L);
    assertThat(response.items().get(0).eventType())
        .isEqualTo(NotificationEventType.REPORT_SUBMITTED);
    assertThat(response.page()).isZero();
    assertThat(response.size()).isEqualTo(20);
    assertThat(response.totalElements()).isEqualTo(1L);

    verify(notificationRepository).findNotifications(TENANT_ID, USER_ID, false, pageable);
  }

  @Test
  @DisplayName("읽지 않은 알림만 조회한다")
  void getsUnreadNotifications() {
    PageRequest pageable = PageRequest.of(0, 20);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, true, pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 0));

    NotificationPageResponse response = queryService.getNotifications(principal, true, 0, 20);

    assertThat(response.items()).isEmpty();

    verify(notificationRepository).findNotifications(TENANT_ID, USER_ID, true, pageable);
  }

  @Test
  @DisplayName("다음 페이지를 조회한다")
  void getsNextPage() {
    PageRequest pageable = PageRequest.of(1, 10);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 15));

    NotificationPageResponse response = queryService.getNotifications(principal, false, 1, 10);

    assertThat(response.page()).isEqualTo(1);
    assertThat(response.size()).isEqualTo(10);
    assertThat(response.totalElements()).isEqualTo(15L);
    assertThat(response.totalPages()).isEqualTo(2);
  }

  @Test
  @DisplayName("인증 정보가 없으면 조회할 수 없다")
  void rejectsNullPrincipal() {
    assertThatThrownBy(() -> queryService.getNotifications(null, false, 0, 20))
        .isInstanceOf(NullPointerException.class);

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("음수 페이지 번호를 거부한다")
  void rejectsNegativePage() {
    assertThatThrownBy(() -> queryService.getNotifications(principal, false, -1, 20))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_INVALID_PAGE));

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("페이지 크기가 0이면 조회할 수 없다")
  void rejectsZeroSize() {
    assertThatThrownBy(() -> queryService.getNotifications(principal, false, 0, 0))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_INVALID_PAGE));

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("최대 페이지 크기를 초과하면 조회할 수 없다")
  void rejectsOversizedPage() {
    assertThatThrownBy(() -> queryService.getNotifications(principal, false, 0, 101))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_INVALID_PAGE));

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("ページサイズ1を許可する")
  void acceptsMinimumPageSize() {
    PageRequest pageable = PageRequest.of(0, 1);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 0));

    NotificationPageResponse response = queryService.getNotifications(principal, false, 0, 1);

    assertThat(response.size()).isEqualTo(1);

    verify(notificationRepository).findNotifications(TENANT_ID, USER_ID, false, pageable);
  }

  @Test
  @DisplayName("ページサイズ100を許可する")
  void acceptsMaximumPageSize() {
    PageRequest pageable = PageRequest.of(0, 100);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 0));

    NotificationPageResponse response = queryService.getNotifications(principal, false, 0, 100);

    assertThat(response.size()).isEqualTo(100);

    verify(notificationRepository).findNotifications(TENANT_ID, USER_ID, false, pageable);
  }

  @Test
  @DisplayName("負のページサイズを拒否する")
  void rejectsNegativePageSize() {
    assertThatThrownBy(() -> queryService.getNotifications(principal, false, 0, -1))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_INVALID_PAGE));

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("ACCOUNTスコープでの通知一覧取得を拒否する")
  void rejectsAccountScope() {
    AuthenticatedUser account =
        new AuthenticatedUser(USER_ID, "tester@example.com", "テストユーザー", UserStatus.ACTIVE);

    assertThatThrownBy(() -> queryService.getNotifications(account, false, 0, 20))
        .isInstanceOf(AccessDeniedException.class);

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("選択中の会社IDを検索条件に使用する")
  void usesSelectedTenant() {
    Long selectedTenantId = 99L;

    AuthenticatedUser otherTenant =
        new AuthenticatedUser(
            USER_ID,
            "tester@example.com",
            "テストユーザー",
            UserStatus.ACTIVE,
            TenantContext.tenant(selectedTenantId));

    PageRequest pageable = PageRequest.of(0, 20);

    when(notificationRepository.findNotifications(selectedTenantId, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 0));

    queryService.getNotifications(otherTenant, false, 0, 20);

    verify(notificationRepository).findNotifications(selectedTenantId, USER_ID, false, pageable);

    verifyNoMoreInteractions(notificationRepository);
  }

  @Test
  @DisplayName("認証済みユーザーIDを受信者の検索条件に使用する")
  void usesAuthenticatedRecipient() {
    Long selectedUserId = 999L;

    AuthenticatedUser otherUser =
        new AuthenticatedUser(
            selectedUserId,
            "other@example.com",
            "別ユーザー",
            UserStatus.ACTIVE,
            TenantContext.tenant(TENANT_ID));

    PageRequest pageable = PageRequest.of(0, 20);

    when(notificationRepository.findNotifications(TENANT_ID, selectedUserId, true, pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 0));

    queryService.getNotifications(otherUser, true, 0, 20);

    verify(notificationRepository).findNotifications(TENANT_ID, selectedUserId, true, pageable);

    verifyNoMoreInteractions(notificationRepository);
  }

  @Test
  @DisplayName("既読通知の全レスポンス項目を正しく変換する")
  void mapsReadNotificationFields() {
    Notification notification = createNotification();

    LocalDateTime createdAt = LocalDateTime.of(2026, 12, 18, 10, 0);

    LocalDateTime readAt = createdAt.plusMinutes(5);

    ReflectionTestUtils.setField(notification, "id", 901L);
    ReflectionTestUtils.setField(notification, "createdAt", createdAt);

    notification.markAsRead(readAt);

    PageRequest pageable = PageRequest.of(0, 20);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(notification), pageable, 1));

    NotificationSummary item =
        queryService.getNotifications(principal, false, 0, 20).items().get(0);

    assertThat(item.id()).isEqualTo(901L);
    assertThat(item.assignmentId()).isEqualTo(301L);
    assertThat(item.reportId()).isEqualTo(701L);
    assertThat(item.eventType()).isEqualTo(NotificationEventType.REPORT_SUBMITTED);
    assertThat(item.message()).isEqualTo(notification.getMessage());
    assertThat(item.createdAt()).isEqualTo(createdAt);
    assertThat(item.readAt()).isEqualTo(readAt);
  }

  @Test
  @DisplayName("未読の業務割当通知は報告IDと既読日時がnullになる")
  void mapsUnreadAssignmentNotification() {
    Notification notification =
        Notification.create(
            TENANT_ID,
            USER_ID,
            301L,
            null,
            NotificationEventType.TASK_ASSIGNED,
            "TASK_ASSIGNED:301:1",
            "新しい業務が割り当てられました。");

    LocalDateTime createdAt = LocalDateTime.of(2026, 12, 18, 10, 0);

    ReflectionTestUtils.setField(notification, "id", 902L);
    ReflectionTestUtils.setField(notification, "createdAt", createdAt);

    PageRequest pageable = PageRequest.of(0, 20);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, true, pageable))
        .thenReturn(new PageImpl<>(List.of(notification), pageable, 1));

    NotificationSummary item = queryService.getNotifications(principal, true, 0, 20).items().get(0);

    assertThat(item.id()).isEqualTo(902L);
    assertThat(item.assignmentId()).isEqualTo(301L);
    assertThat(item.reportId()).isNull();
    assertThat(item.eventType()).isEqualTo(NotificationEventType.TASK_ASSIGNED);
    assertThat(item.createdAt()).isEqualTo(createdAt);
    assertThat(item.readAt()).isNull();
  }

  @Test
  @DisplayName("空のページでもページング情報を維持する")
  void preservesEmptyPageMetadata() {
    PageRequest pageable = PageRequest.of(3, 10);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 0));

    NotificationPageResponse response = queryService.getNotifications(principal, false, 3, 10);

    assertThat(response.items()).isEmpty();
    assertThat(response.page()).isEqualTo(3);
    assertThat(response.size()).isEqualTo(10);
    assertThat(response.totalElements()).isZero();
    assertThat(response.totalPages()).isZero();
  }

  @Test
  @DisplayName("Repositoryから返された通知の順序を維持する")
  void preservesRepositoryOrder() {
    Notification newest = createNotification();
    Notification oldest = createNotification();

    ReflectionTestUtils.setField(newest, "id", 902L);
    ReflectionTestUtils.setField(oldest, "id", 901L);

    PageRequest pageable = PageRequest.of(0, 20);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(newest, oldest), pageable, 2));

    NotificationPageResponse response = queryService.getNotifications(principal, false, 0, 20);

    assertThat(response.items()).extracting(NotificationSummary::id).containsExactly(902L, 901L);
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
            () -> queryService.getNotifications(authzPrincipal(), false, 0, 20))
        .isInstanceOf(type)
        .isSameAs(failure);

    org.mockito.Mockito.verify(membershipAccess).requireTenant(10L, 20L);

    org.mockito.Mockito.verifyNoInteractions(notificationRepository);
  }

  @Test
  void validatesMembershipBeforeRepositoryAccess() {
    org.mockito.Mockito.when(
            notificationRepository.findNotifications(
                20L, 10L, false, org.springframework.data.domain.PageRequest.of(0, 20)))
        .thenReturn(
            org.springframework.data.domain.Page.empty(
                org.springframework.data.domain.PageRequest.of(0, 20)));

    queryService.getNotifications(authzPrincipal(), false, 0, 20);

    org.mockito.InOrder order =
        org.mockito.Mockito.inOrder(membershipAccess, notificationRepository);

    order.verify(membershipAccess).requireTenant(10L, 20L);
    order
        .verify(notificationRepository)
        .findNotifications(20L, 10L, false, org.springframework.data.domain.PageRequest.of(0, 20));
  }
}
