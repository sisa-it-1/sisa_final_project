package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.repository.NotificationRepository;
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
class NotificationRepositoryIntegrationTest {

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

  @Test
  @DisplayName("自分の通知一覧を取得できる")
  void findsOwnNotifications() {
    assertThat(find(false, 0, 20).getContent())
        .extracting(Notification::getId)
        .containsExactly(newest, middle, oldest);
  }

  @Test
  @DisplayName("同じユーザーでも他社の通知を取得できない")
  void excludesOtherTenantNotifications() {
    assertThat(find(false, 0, 20).getContent())
        .extracting(Notification::getId)
        .doesNotContain(otherTenant);

    assertThat(
            repository
                .findNotifications(second.tenantId(), first.userId(), false, PageRequest.of(0, 20))
                .getContent())
        .extracting(Notification::getId)
        .containsExactly(otherTenant);
  }

  @Test
  @DisplayName("同じ会社でも他の受信者の通知を取得できない")
  void excludesOtherRecipientNotifications() {
    assertThat(find(false, 0, 20).getContent())
        .extracting(Notification::getId)
        .doesNotContain(otherRecipient);

    assertThat(
            repository
                .findNotifications(first.tenantId(), anotherRecipient, false, PageRequest.of(0, 20))
                .getContent())
        .extracting(Notification::getId)
        .containsExactly(otherRecipient);
  }

  @Test
  @DisplayName("未読通知のみを取得できる")
  void findsUnreadNotifications() {
    assertThat(find(true, 0, 20).getContent())
        .extracting(Notification::getId)
        .containsExactly(newest, oldest);

    assertThat(find(true, 0, 20).getContent())
        .allMatch(notification -> notification.getReadAt() == null);
  }

  @Test
  @DisplayName("全件検索では既読と未読の両方を取得できる")
  void includesReadAndUnreadNotifications() {
    var notifications = find(false, 0, 20).getContent();

    assertThat(notifications)
        .filteredOn(notification -> notification.getReadAt() != null)
        .extracting(Notification::getId)
        .containsExactly(middle);

    assertThat(notifications)
        .filteredOn(notification -> notification.getReadAt() == null)
        .extracting(Notification::getId)
        .containsExactly(newest, oldest);
  }

  @Test
  @DisplayName("作成日時の降順で通知を取得する")
  void sortsByCreatedAtDescending() {
    Long latestTime =
        insertNotification(first, first.userId(), "LATEST_TIME", BASE_TIME.plusDays(1), null);

    Long earlierTime =
        insertNotification(first, first.userId(), "EARLIER_TIME", BASE_TIME.minusDays(1), null);

    assertThat(earlierTime).isGreaterThan(latestTime);

    assertThat(find(false, 0, 20).getContent())
        .extracting(Notification::getId)
        .containsExactly(latestTime, newest, middle, oldest, earlierTime);
  }

  @Test
  @DisplayName("作成日時が同じ場合はIDの降順で取得する")
  void sortsByIdDescendingWhenCreatedAtMatches() {
    Long sameTime =
        insertNotification(first, first.userId(), "SAME_TIME", BASE_TIME.plusMinutes(2), null);

    assertThat(sameTime).isGreaterThan(newest);

    assertThat(find(false, 0, 20).getContent())
        .extracting(Notification::getId)
        .containsExactly(sameTime, newest, middle, oldest);
  }

  @Test
  @DisplayName("最初のページを正しく取得できる")
  void findsFirstPage() {
    Page<Notification> page = find(false, 0, 2);

    assertThat(page.getContent()).extracting(Notification::getId).containsExactly(newest, middle);

    assertThat(page.getNumber()).isZero();
    assertThat(page.getSize()).isEqualTo(2);
    assertThat(page.getTotalElements()).isEqualTo(3L);
    assertThat(page.getTotalPages()).isEqualTo(2);
    assertThat(page.hasNext()).isTrue();
    assertThat(page.hasPrevious()).isFalse();
  }

  @Test
  @DisplayName("次のページを重複なく取得できる")
  void findsSecondPage() {
    Page<Notification> page = find(false, 1, 2);

    assertThat(page.getContent()).extracting(Notification::getId).containsExactly(oldest);

    assertThat(page.getNumber()).isEqualTo(1);
    assertThat(page.getTotalElements()).isEqualTo(3L);
    assertThat(page.getTotalPages()).isEqualTo(2);
    assertThat(page.hasNext()).isFalse();
    assertThat(page.hasPrevious()).isTrue();
  }

  @Test
  @DisplayName("件数検索にも会社・受信者・未読条件が適用される")
  void countsOnlyMatchingNotifications() {
    Page<Notification> all = find(false, 0, 1);
    Page<Notification> unread = find(true, 0, 1);

    assertThat(all.getContent()).hasSize(1);
    assertThat(all.getTotalElements()).isEqualTo(3L);
    assertThat(all.getTotalPages()).isEqualTo(3);

    assertThat(unread.getContent()).hasSize(1);
    assertThat(unread.getTotalElements()).isEqualTo(2L);
    assertThat(unread.getTotalPages()).isEqualTo(2);
  }

  @Test
  @DisplayName("通知がない受信者には空のページを返す")
  void returnsEmptyPage() {
    Page<Notification> page =
        repository.findNotifications(
            second.tenantId(), second.userId(), false, PageRequest.of(0, 20));

    assertThat(page.getContent()).isEmpty();
    assertThat(page.getTotalElements()).isZero();
    assertThat(page.getTotalPages()).isZero();
  }

  @Test
  @DisplayName("会社・受信者・IDが一致する通知を取得できる")
  void findsNotificationByScopedId() {
    var notification =
        repository.findByTenantIdAndRecipientUserIdAndId(first.tenantId(), first.userId(), newest);

    assertThat(notification).isPresent();
    assertThat(notification.orElseThrow().getId()).isEqualTo(newest);
    assertThat(notification.orElseThrow().getEventKey()).isEqualTo("NEWEST");
  }

  @Test
  @DisplayName("同じ受信者でも他社の通知をIDで取得できない")
  void rejectsOtherTenantById() {
    assertThat(
            repository.findByTenantIdAndRecipientUserIdAndId(
                first.tenantId(), first.userId(), otherTenant))
        .isEmpty();
  }

  @Test
  @DisplayName("同じ会社でも他の受信者の通知をIDで取得できない")
  void rejectsOtherRecipientById() {
    assertThat(
            repository.findByTenantIdAndRecipientUserIdAndId(
                first.tenantId(), first.userId(), otherRecipient))
        .isEmpty();
  }

  @Test
  @DisplayName("存在しない通知IDでは空の結果を返す")
  void returnsEmptyForUnknownId() {
    assertThat(
            repository.findByTenantIdAndRecipientUserIdAndId(
                first.tenantId(), first.userId(), Long.MAX_VALUE))
        .isEmpty();
  }

  @Test
  @DisplayName("同じ会社・受信者・イベントキーの通知が存在する")
  void findsExistingEventKey() {
    assertThat(
            repository.existsByTenantIdAndRecipientUserIdAndEventKey(
                first.tenantId(), first.userId(), "NEWEST"))
        .isTrue();
  }

  @Test
  @DisplayName("存在しないイベントキーではfalseを返す")
  void returnsFalseForUnknownEventKey() {
    assertThat(
            repository.existsByTenantIdAndRecipientUserIdAndEventKey(
                first.tenantId(), first.userId(), "UNKNOWN"))
        .isFalse();
  }

  @Test
  @DisplayName("同じユーザーでも他社のイベントキーを検出しない")
  void isolatesEventKeyByTenant() {
    assertThat(
            repository.existsByTenantIdAndRecipientUserIdAndEventKey(
                first.tenantId(), first.userId(), "OTHER_TENANT"))
        .isFalse();

    assertThat(
            repository.existsByTenantIdAndRecipientUserIdAndEventKey(
                second.tenantId(), first.userId(), "OTHER_TENANT"))
        .isTrue();
  }

  @Test
  @DisplayName("同じ会社でも他の受信者のイベントキーを検出しない")
  void isolatesEventKeyByRecipient() {
    assertThat(
            repository.existsByTenantIdAndRecipientUserIdAndEventKey(
                first.tenantId(), first.userId(), "OTHER_RECIPIENT"))
        .isFalse();

    assertThat(
            repository.existsByTenantIdAndRecipientUserIdAndEventKey(
                first.tenantId(), anotherRecipient, "OTHER_RECIPIENT"))
        .isTrue();
  }

  @Test
  @DisplayName("イベントキーの大文字と小文字を区別する")
  void distinguishesEventKeyCase() {
    assertThat(
            repository.existsByTenantIdAndRecipientUserIdAndEventKey(
                first.tenantId(), first.userId(), "NEWEST"))
        .isTrue();

    assertThat(
            repository.existsByTenantIdAndRecipientUserIdAndEventKey(
                first.tenantId(), first.userId(), "newest"))
        .isFalse();
  }

  @Test
  @DisplayName("通知エンティティを保存して再取得できる")
  void persistsNewNotification() {
    Notification notification =
        Notification.create(
            first.tenantId(),
            first.userId(),
            first.assignmentId(),
            null,
            NotificationEventType.TASK_ASSIGNED,
            "JPA_CREATED",
            "新規通知");

    Long id = repository.saveAndFlush(notification).getId();

    assertThat(id).isNotNull();

    entityManager.clear();

    Notification reloaded =
        repository
            .findByTenantIdAndRecipientUserIdAndId(first.tenantId(), first.userId(), id)
            .orElseThrow();

    assertThat(reloaded.getId()).isEqualTo(id);
    assertThat(reloaded.getTenantId()).isEqualTo(first.tenantId());
    assertThat(reloaded.getRecipientUserId()).isEqualTo(first.userId());
    assertThat(reloaded.getAssignmentId()).isEqualTo(first.assignmentId());
    assertThat(reloaded.getReportId()).isNull();
    assertThat(reloaded.getEventType()).isEqualTo(NotificationEventType.TASK_ASSIGNED);
    assertThat(reloaded.getEventKey()).isEqualTo("JPA_CREATED");
    assertThat(reloaded.getMessage()).isEqualTo("新規通知");
    assertThat(reloaded.getReadAt()).isNull();
    assertThat(reloaded.getCreatedAt()).isNotNull();
    assertThat(reloaded.getUpdatedAt()).isNotNull();
  }

  @Test
  @DisplayName("既読状態がデータベースに反映される")
  void persistsReadState() {
    LocalDateTime readAt = BASE_TIME.plusHours(1);

    Notification notification = loadOwn(newest);

    assertThat(notification.getReadAt()).isNull();

    notification.markAsRead(readAt);

    entityManager.flush();
    entityManager.clear();

    assertThat(loadOwn(newest).getReadAt()).isEqualTo(readAt);

    assertThat(
            jdbc.queryForObject(
                "SELECT read_at FROM notifications WHERE id = ?", LocalDateTime.class, newest))
        .isEqualTo(readAt);
  }

  @Test
  @DisplayName("既読処理を繰り返しても最初の既読日時を保持する")
  void preservesFirstReadTimestamp() {
    LocalDateTime firstReadAt = BASE_TIME.plusHours(1);
    LocalDateTime secondReadAt = BASE_TIME.plusHours(2);

    loadOwn(newest).markAsRead(firstReadAt);

    entityManager.flush();
    entityManager.clear();

    loadOwn(newest).markAsRead(secondReadAt);

    entityManager.flush();
    entityManager.clear();

    assertThat(loadOwn(newest).getReadAt()).isEqualTo(firstReadAt);
  }

  @Test
  @DisplayName("既読処理後に未読一覧と件数が更新される")
  void updatesUnreadPageAfterMarkingRead() {
    assertThat(find(true, 0, 1).getTotalElements()).isEqualTo(2L);

    loadOwn(newest).markAsRead(BASE_TIME.plusHours(1));

    entityManager.flush();
    entityManager.clear();

    Page<Notification> unread = find(true, 0, 1);

    assertThat(unread.getContent()).extracting(Notification::getId).containsExactly(oldest);

    assertThat(unread.getTotalElements()).isEqualTo(1L);
    assertThat(unread.getTotalPages()).isEqualTo(1);
    assertThat(unread.hasNext()).isFalse();

    assertThat(find(false, 0, 1).getTotalElements()).isEqualTo(3L);
  }

  @Test
  @DisplayName("既読処理が他の通知に影響しない")
  void doesNotModifyOtherNotifications() {
    LocalDateTime readAt = BASE_TIME.plusHours(1);

    loadOwn(newest).markAsRead(readAt);

    entityManager.flush();
    entityManager.clear();

    assertThat(loadOwn(newest).getReadAt()).isEqualTo(readAt);
    assertThat(loadOwn(oldest).getReadAt()).isNull();
    assertThat(loadOwn(middle).getReadAt()).isEqualTo(BASE_TIME.plusMinutes(2));

    Notification tenantNotification =
        repository
            .findByTenantIdAndRecipientUserIdAndId(second.tenantId(), first.userId(), otherTenant)
            .orElseThrow();

    Notification recipientNotification =
        repository
            .findByTenantIdAndRecipientUserIdAndId(
                first.tenantId(), anotherRecipient, otherRecipient)
            .orElseThrow();

    assertThat(tenantNotification.getReadAt()).isNull();
    assertThat(recipientNotification.getReadAt()).isNull();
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
}
