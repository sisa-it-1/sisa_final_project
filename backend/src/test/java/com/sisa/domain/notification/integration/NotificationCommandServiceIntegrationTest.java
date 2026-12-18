package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.notification.dto.response.NotificationReadResponse;
import com.sisa.domain.notification.dto.response.NotificationSummary;
import com.sisa.domain.notification.error.NotificationErrorCode;
import com.sisa.domain.notification.service.NotificationCommandService;
import com.sisa.domain.notification.service.NotificationQueryService;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class NotificationCommandServiceIntegrationTest {
  @Autowired private NotificationCommandService commandService;
  @Autowired private NotificationQueryService queryService;

  private static final LocalDateTime BASE_TIME = LocalDateTime.of(2026, 1, 1, 12, 0);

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

  private AuthenticatedUser ownPrincipal() {
    return notificationPrincipal(first.tenantId(), first.userId());
  }

  private LocalDateTime persistedReadAt(Long id) {
    return jdbc.queryForObject(
        "SELECT read_at FROM notifications WHERE id = ?", LocalDateTime.class, id);
  }

  private void flushAndClear() {
    entityManager.flush();
    entityManager.clear();
  }

  private void assertNotFound(Long id) {
    assertThatThrownBy(() -> commandService.markAsRead(ownPrincipal(), id))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(NotificationErrorCode.NTF_NOT_FOUND));
  }

  @Test
  @DisplayName("本人の通知を既読にしてDBへ反映する")
  void persistsReadState() {
    assertThat(persistedReadAt(oldest)).isNull();
    NotificationReadResponse response = commandService.markAsRead(ownPrincipal(), oldest);
    flushAndClear();
    assertThat(response.id()).isEqualTo(oldest);
    assertThat(response.readAt()).isNotNull().isEqualTo(persistedReadAt(oldest));
    assertThat(persistedReadAt(newest)).isNull();
  }

  @Test
  @DisplayName("繰り返しの既読処理で最初の日時を維持する")
  void preservesFirstReadAt() {
    NotificationReadResponse initial = commandService.markAsRead(ownPrincipal(), oldest);
    flushAndClear();
    assertThat(initial.readAt()).isNotNull();
    NotificationReadResponse repeated = commandService.markAsRead(ownPrincipal(), oldest);
    flushAndClear();
    assertThat(repeated.readAt()).isEqualTo(initial.readAt());
    assertThat(persistedReadAt(oldest)).isEqualTo(initial.readAt());
  }

  @Test
  @DisplayName("DBに保存済みの既読日時を上書きしない")
  void preservesExistingReadAt() {
    LocalDateTime original = BASE_TIME.plusMinutes(2);
    assertThat(persistedReadAt(middle)).isEqualTo(original);
    assertThat(commandService.markAsRead(ownPrincipal(), middle).readAt()).isEqualTo(original);
    flushAndClear();
    assertThat(persistedReadAt(middle)).isEqualTo(original);
  }

  @Test
  @DisplayName("同じ会社の別ユーザーの通知を変更できない")
  void rejectsOtherRecipient() {
    assertNotFound(otherRecipient);
    flushAndClear();
    assertThat(persistedReadAt(otherRecipient)).isNull();
  }

  @Test
  @DisplayName("同じユーザーでも他社の通知を変更できない")
  void rejectsOtherTenant() {
    assertNotFound(otherTenant);
    flushAndClear();
    assertThat(persistedReadAt(otherTenant)).isNull();
  }

  @Test
  @DisplayName("存在しない通知を拒否する")
  void rejectsMissingNotification() {
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE id = ?", Long.class, Long.MAX_VALUE))
        .isZero();
    assertNotFound(Long.MAX_VALUE);
  }

  @Test
  @DisplayName("不正な通知IDを拒否する")
  void rejectsInvalidNotificationIds() {
    assertNotFound(null);
    assertNotFound(0L);
    assertNotFound(-1L);
    assertThat(persistedReadAt(oldest)).isNull();
  }

  @Test
  @DisplayName("ACCOUNTスコープの既読処理を拒否する")
  void rejectsAccountScope() {
    AuthenticatedUser account =
        new AuthenticatedUser(
            first.userId(), "notification@example.com", "通知テスト", UserStatus.ACTIVE);
    assertThatThrownBy(() -> commandService.markAsRead(account, oldest))
        .isInstanceOf(AccessDeniedException.class);
    assertThat(persistedReadAt(oldest)).isNull();
  }

  @Test
  @DisplayName("UTCのマイクロ秒精度で既読日時を保存する")
  void persistsUtcMicroseconds() {
    LocalDateTime before = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    NotificationReadResponse response = commandService.markAsRead(ownPrincipal(), oldest);
    LocalDateTime after = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    flushAndClear();
    assertThat(response.readAt()).isNotNull().isBetween(before, after);
    assertThat(response.readAt().getNano() % 1000).isZero();
    assertThat(persistedReadAt(oldest)).isEqualTo(response.readAt());
  }

  @Test
  @DisplayName("既読にした通知を未読一覧から除外する")
  void removesReadNotificationFromUnreadList() {
    assertThat(queryService.getNotifications(ownPrincipal(), true, 0, 20).items())
        .extracting(NotificationSummary::id)
        .containsExactly(newest, oldest);
    commandService.markAsRead(ownPrincipal(), oldest);
    flushAndClear();
    var result = queryService.getNotifications(ownPrincipal(), true, 0, 20);
    assertThat(result.items()).extracting(NotificationSummary::id).containsExactly(newest);
    assertThat(result.totalElements()).isEqualTo(1L);
    assertThat(queryService.getNotifications(ownPrincipal(), false, 0, 20).totalElements())
        .isEqualTo(3L);
  }
}
