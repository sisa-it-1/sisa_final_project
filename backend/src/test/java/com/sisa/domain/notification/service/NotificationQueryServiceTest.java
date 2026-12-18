package com.sisa.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.sisa.domain.notification.dto.response.NotificationSummary;
import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.report.dto.response.ReportPageResponse;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class NotificationQueryServiceTest {

  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 101L;

  private NotificationRepository notificationRepository;
  private NotificationQueryService queryService;
  private AuthenticatedUser principal;

  @BeforeEach
  void setUp() {
    notificationRepository = mock(NotificationRepository.class);
    queryService = new NotificationQueryService(notificationRepository);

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

    ReportPageResponse<NotificationSummary> response =
        queryService.getNotifications(principal, false, 0, 20);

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

    ReportPageResponse<NotificationSummary> response =
        queryService.getNotifications(principal, true, 0, 20);

    assertThat(response.items()).isEmpty();

    verify(notificationRepository).findNotifications(TENANT_ID, USER_ID, true, pageable);
  }

  @Test
  @DisplayName("다음 페이지를 조회한다")
  void getsNextPage() {
    PageRequest pageable = PageRequest.of(1, 10);

    when(notificationRepository.findNotifications(TENANT_ID, USER_ID, false, pageable))
        .thenReturn(new PageImpl<>(List.of(), pageable, 15));

    ReportPageResponse<NotificationSummary> response =
        queryService.getNotifications(principal, false, 1, 10);

    assertThat(response.page()).isEqualTo(1);
    assertThat(response.size()).isEqualTo(10);
    assertThat(response.totalElements()).isEqualTo(15L);
    assertThat(response.totalPages()).isEqualTo(2);
  }

  @Test
  @DisplayName("인증 정보가 없으면 조회할 수 없다")
  void rejectsNullPrincipal() {
    assertThatThrownBy(() -> queryService.getNotifications(null, false, 0, 20))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("음수 페이지 번호를 거부한다")
  void rejectsNegativePage() {
    assertThatThrownBy(() -> queryService.getNotifications(principal, false, -1, 20))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("페이지 크기가 0이면 조회할 수 없다")
  void rejectsZeroSize() {
    assertThatThrownBy(() -> queryService.getNotifications(principal, false, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("최대 페이지 크기를 초과하면 조회할 수 없다")
  void rejectsOversizedPage() {
    assertThatThrownBy(() -> queryService.getNotifications(principal, false, 0, 101))
        .isInstanceOf(IllegalArgumentException.class);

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
