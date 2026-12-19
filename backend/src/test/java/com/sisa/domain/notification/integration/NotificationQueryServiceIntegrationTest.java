package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.notification.dto.response.NotificationPageResponse;
import com.sisa.domain.notification.dto.response.NotificationSummary;
import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.notification.service.NotificationQueryService;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 通知Repositoryの検索条件、アクセス範囲及びページングを検証する。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class NotificationQueryServiceIntegrationTest {

  @Autowired private NotificationQueryService queryService;

  private static final LocalDateTime BASE_TIME = LocalDateTime.of(2026, 1, 1, 12, 0);

  @Autowired private NotificationRepository repository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;

  private Fixture first;
  private Fixture second;
  private Long anotherRecipient;

  private Long oldest;
  private Long middle;
  private Long newest;
  private Long otherTenant;
  private Long otherRecipient;

  @BeforeEach
  void setUp() {
    first = createFixture();
    second = createFixture();

    anotherRecipient = createUser();
    addMembership(first.tenantId(), anotherRecipient);

    // The same user belongs to two tenants.
    addMembership(second.tenantId(), first.userId());

    oldest = insertNotification(first, first.userId(), "OLDEST", BASE_TIME, null);

    middle =
        insertNotification(
            first, first.userId(), "MIDDLE", BASE_TIME.plusMinutes(1), BASE_TIME.plusMinutes(2));

    newest = insertNotification(first, first.userId(), "NEWEST", BASE_TIME.plusMinutes(2), null);

    otherTenant =
        insertNotification(second, first.userId(), "OTHER_TENANT", BASE_TIME.plusMinutes(3), null);

    otherRecipient =
        insertNotification(
            first, anotherRecipient, "OTHER_RECIPIENT", BASE_TIME.plusMinutes(4), null);

    entityManager.clear();
  }

  private Notification loadOwn(Long id) {
    return repository
        .findByTenantIdAndRecipientUserIdAndId(first.tenantId(), first.userId(), id)
        .orElseThrow();
  }

  private Page<Notification> find(boolean unreadOnly, int page, int size) {
    return repository.findNotifications(
        first.tenantId(), first.userId(), unreadOnly, PageRequest.of(page, size));
  }

  private Long insertNotification(
      Fixture fixture,
      Long recipientId,
      String eventKey,
      LocalDateTime createdAt,
      LocalDateTime readAt) {
    jdbc.update(
        """
        INSERT INTO notifications
          (tenant_id, recipient_user_id, assignment_id,
           event_type, event_key, message,
           read_at, created_at, updated_at)
        VALUES (?, ?, ?, 'TASK_ASSIGNED', ?, '通知テスト', ?, ?, ?)
        """,
        fixture.tenantId(),
        recipientId,
        fixture.assignmentId(),
        eventKey,
        readAt,
        createdAt,
        createdAt);

    return lastId();
  }

  private Fixture createFixture() {
    Long userId = createUser();

    jdbc.update(
        """
        INSERT INTO tenants (name, created_at, updated_at)
        VALUES (?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        "notification-" + UUID.randomUUID());

    Long tenantId = lastId();

    addMembership(tenantId, userId);

    Long assignmentId = createAssignment(tenantId, userId);
    Long reportId = createReport(tenantId, assignmentId, userId);

    return new Fixture(tenantId, userId, assignmentId, reportId);
  }

  private Long createUser() {
    jdbc.update(
        """
        INSERT INTO users
          (email, display_name, status, email_verified_at, created_at, updated_at)
        VALUES (?, '通知テスト', 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        UUID.randomUUID() + "@example.com");

    return lastId();
  }

  private void addMembership(Long tenantId, Long userId) {
    jdbc.update(
        """
        INSERT INTO tenant_memberships
          (tenant_id, user_id, role, joined_at, created_at, updated_at)
        VALUES (?, ?, 'HQ_ADMIN',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId);
  }

  private Long createAssignment(Long tenantId, Long userId) {
    jdbc.update(
        """
        INSERT INTO branches (tenant_id, name, created_at, updated_at)
        VALUES (?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        "branch-" + UUID.randomUUID());

    Long branchId = lastId();

    jdbc.update(
        """
        INSERT INTO tasks
          (tenant_id, created_by, title, created_at, updated_at)
        VALUES (?, ?, '通知テスト', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId);

    Long taskId = lastId();

    jdbc.update(
        """
        INSERT INTO task_assignments
          (tenant_id, task_id, branch_id, assigned_by,
           assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        taskId,
        branchId,
        userId);

    return lastId();
  }

  private Long createReport(Long tenantId, Long assignmentId, Long userId) {
    jdbc.update(
        """
        INSERT INTO reports
          (tenant_id, assignment_id, revision_no, submitted_by, memo,
           submitted_at, created_at, updated_at)
        VALUES (?, ?, 1, ?, '報告テスト',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        assignmentId,
        userId);

    return lastId();
  }

  private Long lastId() {
    return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
  }

  private record Fixture(Long tenantId, Long userId, Long assignmentId, Long reportId) {}

  private AuthenticatedUser notificationPrincipal(Long tenantId, Long userId) {
    return new AuthenticatedUser(
        userId,
        "notification@example.com",
        "通知テスト",
        UserStatus.ACTIVE,
        TenantContext.tenant(tenantId));
  }

  private NotificationPageResponse queryNotifications(boolean unreadOnly, int page, int size) {
    return queryService.getNotifications(
        notificationPrincipal(first.tenantId(), first.userId()), unreadOnly, page, size);
  }

  @Test
  @DisplayName("現在の会社と受信者の通知一覧を取得する")
  void returnsOwnNotifications() {
    NotificationPageResponse result = queryNotifications(false, 0, 20);

    assertThat(result.items())
        .extracting(NotificationSummary::id)
        .containsExactly(newest, middle, oldest);

    assertThat(result.totalElements()).isEqualTo(3L);
    assertThat(result.totalPages()).isEqualTo(1);
  }

  @Test
  @DisplayName("未読通知だけを取得する")
  void returnsUnreadNotifications() {
    NotificationPageResponse result = queryNotifications(true, 0, 20);

    assertThat(result.items()).extracting(NotificationSummary::id).containsExactly(newest, oldest);

    assertThat(result.totalElements()).isEqualTo(2L);
    assertThat(result.items()).allSatisfy(item -> assertThat(item.readAt()).isNull());
  }

  @Test
  @DisplayName("同じユーザーでも他社の通知を分離する")
  void isolatesTenants() {
    NotificationPageResponse result =
        queryService.getNotifications(
            notificationPrincipal(second.tenantId(), first.userId()), false, 0, 20);

    assertThat(result.items()).extracting(NotificationSummary::id).containsExactly(otherTenant);

    assertThat(result.totalElements()).isEqualTo(1L);
  }

  @Test
  @DisplayName("同じ会社でも受信者ごとに通知を分離する")
  void isolatesRecipients() {
    NotificationPageResponse result =
        queryService.getNotifications(
            notificationPrincipal(first.tenantId(), anotherRecipient), false, 0, 20);

    assertThat(result.items()).extracting(NotificationSummary::id).containsExactly(otherRecipient);

    assertThat(result.totalElements()).isEqualTo(1L);
  }

  @Test
  @DisplayName("ページ分割と総件数を正しく返す")
  void returnsPaginationMetadata() {
    NotificationPageResponse firstPage = queryNotifications(false, 0, 2);

    NotificationPageResponse secondPage = queryNotifications(false, 1, 2);

    assertThat(firstPage.items())
        .extracting(NotificationSummary::id)
        .containsExactly(newest, middle);

    assertThat(secondPage.items()).extracting(NotificationSummary::id).containsExactly(oldest);

    assertThat(firstPage.page()).isZero();
    assertThat(secondPage.page()).isEqualTo(1);
    assertThat(firstPage.size()).isEqualTo(2);
    assertThat(secondPage.size()).isEqualTo(2);
    assertThat(firstPage.totalElements()).isEqualTo(3L);
    assertThat(secondPage.totalElements()).isEqualTo(3L);
    assertThat(firstPage.totalPages()).isEqualTo(2);
    assertThat(secondPage.totalPages()).isEqualTo(2);
  }

  @Test
  @DisplayName("範囲外のページでは空の一覧を返す")
  void returnsEmptyPage() {
    NotificationPageResponse result = queryNotifications(false, 5, 2);

    assertThat(result.items()).isEmpty();
    assertThat(result.page()).isEqualTo(5);
    assertThat(result.size()).isEqualTo(2);
    assertThat(result.totalElements()).isEqualTo(3L);
    assertThat(result.totalPages()).isEqualTo(2);
  }

  @Test
  @DisplayName("作成日時が同じ場合はIDの降順で取得する")
  void sortsByIdWhenCreatedAtMatches() {
    Long additionalId =
        insertNotification(first, first.userId(), "QUERY_TIE", BASE_TIME.plusMinutes(2), null);

    entityManager.clear();

    NotificationPageResponse result = queryNotifications(false, 0, 20);

    assertThat(result.items())
        .extracting(NotificationSummary::id)
        .containsExactly(additionalId, newest, middle, oldest);
  }

  @Test
  @DisplayName("DBの通知情報をレスポンスDTOへ正しく変換する")
  void mapsPersistedNotificationFields() {
    NotificationPageResponse result = queryNotifications(false, 0, 20);

    NotificationSummary item = result.items().get(1);

    assertThat(item.id()).isEqualTo(middle);
    assertThat(item.assignmentId()).isEqualTo(first.assignmentId());
    assertThat(item.reportId()).isNull();
    assertThat(item.eventType().name()).isEqualTo("TASK_ASSIGNED");
    assertThat(item.message()).isEqualTo("通知テスト");
    assertThat(item.createdAt()).isEqualTo(BASE_TIME.plusMinutes(1));
    assertThat(item.readAt()).isEqualTo(BASE_TIME.plusMinutes(2));
  }
}
