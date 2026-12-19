package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 通知生成サービスの永続化及び重複防止を検証する。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class NotificationCreationServiceIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private NotificationCreationService service;
  @Autowired private NotificationRepository repository;

  @Test
  @DisplayName("業務割当通知をMySQLに保存する")
  void persistsAssignmentNotification() {
    Fixture fixture = createFixture();

    assign(fixture, 1L);

    Notification notification = find(fixture, assignmentKey(fixture, 1L));

    assertThat(notification.getTenantId()).isEqualTo(fixture.tenantId());
    assertThat(notification.getRecipientUserId()).isEqualTo(fixture.userId());
    assertThat(notification.getAssignmentId()).isEqualTo(fixture.assignmentId());
    assertThat(notification.getReportId()).isNull();
    assertThat(notification.getEventType()).isEqualTo(NotificationEventType.TASK_ASSIGNED);
    assertThat(notification.getMessage()).isEqualTo("새 업무가 배정되었습니다.");
    assertThat(notification.getReadAt()).isNull();
    assertThat(notification.getCreatedAt()).isNotNull();
    assertThat(notification.getUpdatedAt()).isNotNull();
  }

  @Test
  @DisplayName("初期バージョン0の通知を保存する")
  void persistsInitialVersion() {
    Fixture fixture = createFixture();

    assign(fixture, 0L);

    assertThat(count(fixture)).isEqualTo(1L);
    assertThat(find(fixture, assignmentKey(fixture, 0L))).isNotNull();
  }

  @Test
  @DisplayName("同一割当イベントを繰り返しても通知は1件だけ保存される")
  void deduplicatesAssignmentEvents() {
    Fixture fixture = createFixture();

    assign(fixture, 1L);
    assign(fixture, 1L);
    assign(fixture, 1L);

    assertThat(count(fixture)).isEqualTo(1L);
  }

  @Test
  @DisplayName("重複登録後も同じトランザクションで処理を継続できる")
  void continuesTransactionAfterDuplicate() {
    Fixture fixture = createFixture();

    assign(fixture, 1L);
    assign(fixture, 1L);
    assign(fixture, 2L);

    assertThat(count(fixture)).isEqualTo(2L);
    assertThat(find(fixture, assignmentKey(fixture, 2L))).isNotNull();
  }

  @Test
  @DisplayName("異なる割当バージョンを別の通知として保存する")
  void distinguishesAssignmentVersions() {
    Fixture fixture = createFixture();

    assign(fixture, 0L);
    assign(fixture, 1L);
    assign(fixture, 2L);

    assertThat(count(fixture)).isEqualTo(3L);

    for (long version = 0; version <= 2; version++) {
      assertThat(find(fixture, assignmentKey(fixture, version))).isNotNull();
    }
  }

  @Test
  @DisplayName("報告承認通知をMySQLに保存する")
  void persistsApprovalNotification() {
    Fixture fixture = createFixture();

    review(fixture, NotificationEventType.REPORT_APPROVED);

    Notification notification = find(fixture, "REPORT_APPROVED:" + fixture.reportId());

    assertThat(notification.getReportId()).isEqualTo(fixture.reportId());
    assertThat(notification.getAssignmentId()).isEqualTo(fixture.assignmentId());
    assertThat(notification.getEventType()).isEqualTo(NotificationEventType.REPORT_APPROVED);
    assertThat(notification.getMessage()).isEqualTo("제출한 업무 보고서가 승인되었습니다.");
    assertThat(notification.getReadAt()).isNull();
  }

  @Test
  @DisplayName("報告差戻し通知をMySQLに保存する")
  void persistsRejectionNotification() {
    Fixture fixture = createFixture();

    review(fixture, NotificationEventType.REPORT_REJECTED);

    Notification notification = find(fixture, "REPORT_REJECTED:" + fixture.reportId());

    assertThat(notification.getReportId()).isEqualTo(fixture.reportId());
    assertThat(notification.getAssignmentId()).isEqualTo(fixture.assignmentId());
    assertThat(notification.getEventType()).isEqualTo(NotificationEventType.REPORT_REJECTED);
    assertThat(notification.getMessage()).isEqualTo("제출한 업무 보고서가 반려되었습니다.");
    assertThat(notification.getReadAt()).isNull();
  }

  @Test
  @DisplayName("同一報告レビューイベントの重複を防止する")
  void deduplicatesReviewEvents() {
    Fixture fixture = createFixture();

    review(fixture, NotificationEventType.REPORT_APPROVED);
    review(fixture, NotificationEventType.REPORT_APPROVED);

    assertThat(count(fixture)).isEqualTo(1L);
  }

  @Test
  @DisplayName("重複登録で既存通知のIDと日時を変更しない")
  void preservesOriginalNotification() {
    Fixture fixture = createFixture();
    String key = assignmentKey(fixture, 1L);

    assign(fixture, 1L);

    Notification before = find(fixture, key);
    Long originalId = before.getId();
    LocalDateTime originalCreatedAt = before.getCreatedAt();
    LocalDateTime originalUpdatedAt = before.getUpdatedAt();

    assign(fixture, 1L);

    assertThat(count(fixture)).isEqualTo(1L);
    assertThat(notificationId(fixture, key)).isEqualTo(originalId);

    assertThat(
            jdbc.queryForObject(
                "SELECT created_at FROM notifications WHERE id = ?",
                LocalDateTime.class,
                originalId))
        .isEqualTo(originalCreatedAt);

    assertThat(
            jdbc.queryForObject(
                "SELECT updated_at FROM notifications WHERE id = ?",
                LocalDateTime.class,
                originalId))
        .isEqualTo(originalUpdatedAt);
  }

  @Test
  @DisplayName("重複登録で既読状態を初期化しない")
  void preservesReadStateOnDuplicate() {
    Fixture fixture = createFixture();
    String key = assignmentKey(fixture, 1L);

    assign(fixture, 1L);

    Long id = notificationId(fixture, key);
    LocalDateTime readAt = LocalDateTime.of(2026, 12, 18, 12, 0);

    jdbc.update("UPDATE notifications SET read_at = ? WHERE id = ?", readAt, id);

    assign(fixture, 1L);

    assertThat(count(fixture)).isEqualTo(1L);

    assertThat(
            jdbc.queryForObject(
                "SELECT read_at FROM notifications WHERE id = ?", LocalDateTime.class, id))
        .isEqualTo(readAt);
  }

  @Test
  @DisplayName("他社の所属しかないユーザーには通知しない")
  void excludesOtherTenantRecipient() {
    Fixture first = createFixture();
    Fixture second = createFixture();

    service.notifyTaskAssigned(first.tenantId(), second.userId(), first.assignmentId(), 1L);

    assertThat(count(first)).isZero();
    assertThat(count(second)).isZero();
    assertThat(countTenant(first.tenantId())).isZero();
    assertThat(countTenant(second.tenantId())).isZero();
  }

  @Test
  @DisplayName("存在しないユーザーには通知しない")
  void excludesMissingRecipient() {
    Fixture fixture = createFixture();

    service.notifyTaskAssigned(fixture.tenantId(), Long.MAX_VALUE, fixture.assignmentId(), 1L);

    assertThat(count(fixture)).isZero();
    assertThat(countTenant(fixture.tenantId())).isZero();
  }

  private void assign(Fixture fixture, Long version) {
    service.notifyTaskAssigned(
        fixture.tenantId(), fixture.userId(), fixture.assignmentId(), version);
  }

  private void review(Fixture fixture, NotificationEventType eventType) {
    service.notifyReportReviewed(
        fixture.tenantId(),
        fixture.userId(),
        fixture.assignmentId(),
        fixture.reportId(),
        eventType);
  }

  private String assignmentKey(Fixture fixture, Long version) {
    return "TASK_ASSIGNED:" + fixture.assignmentId() + ":" + version;
  }

  private Long count(Fixture fixture) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM notifications WHERE tenant_id = ? AND recipient_user_id = ?",
        Long.class,
        fixture.tenantId(),
        fixture.userId());
  }

  private Long countTenant(Long tenantId) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM notifications WHERE tenant_id = ?", Long.class, tenantId);
  }

  private Long notificationId(Fixture fixture, String eventKey) {
    return jdbc.queryForObject(
        "SELECT id FROM notifications WHERE tenant_id = ? AND recipient_user_id = ? AND event_key = ?",
        Long.class,
        fixture.tenantId(),
        fixture.userId(),
        eventKey);
  }

  private Notification find(Fixture fixture, String eventKey) {
    return repository
        .findByTenantIdAndRecipientUserIdAndId(
            fixture.tenantId(), fixture.userId(), notificationId(fixture, eventKey))
        .orElseThrow();
  }

  @Test
  @DisplayName("本社管理者に報告提出通知を保存する")
  void notifiesHeadquartersAdmin() {
    Fixture fixture = createFixture();
    Long admin = createUser();

    createTenantMembership(fixture.tenantId(), admin, "HQ_ADMIN");

    submitReport(fixture);

    assertRecipients(fixture, admin);
  }

  @Test
  @DisplayName("対象支店の管理者に報告提出通知を保存する")
  void notifiesTargetBranchManager() {
    Fixture fixture = createFixture();
    Long manager = createUser();

    addBranchReviewer(fixture, manager, "MANAGER");

    submitReport(fixture);

    assertRecipients(fixture, manager);
  }

  @Test
  @DisplayName("他支店の管理者を通知対象から除外する")
  void excludesOtherBranchManager() {
    Fixture fixture = createFixture();

    Long ownManager = createUser();
    Long otherManager = createUser();

    addBranchReviewer(fixture, ownManager, "MANAGER");

    Long otherMembership = createTenantMembership(fixture.tenantId(), otherManager, "MEMBER");

    Long otherBranch = createAdditionalBranch(fixture.tenantId());

    createBranchMembership(fixture.tenantId(), otherBranch, otherMembership, "MANAGER");

    submitReport(fixture);

    assertRecipients(fixture, ownManager);
  }

  @Test
  @DisplayName("他社の本社管理者及び支店管理者を除外する")
  void excludesOtherTenantReviewers() {
    Fixture fixture = createFixture();
    Fixture other = createFixture();

    Long ownAdmin = createUser();
    Long otherManager = createUser();

    createTenantMembership(fixture.tenantId(), ownAdmin, "HQ_ADMIN");
    addBranchReviewer(other, otherManager, "MANAGER");

    submitReport(fixture);

    assertRecipients(fixture, ownAdmin);
    assertThat(countTenant(other.tenantId())).isZero();
  }

  @Test
  @DisplayName("一般社員及び支店スタッフを通知対象から除外する")
  void excludesOrdinaryMembers() {
    Fixture fixture = createFixture();

    Long member = createUser();
    Long staff = createUser();

    createTenantMembership(fixture.tenantId(), member, "MEMBER");
    addBranchReviewer(fixture, staff, "STAFF");

    submitReport(fixture);

    assertRecipients(fixture);
  }

  @Test
  @DisplayName("報告提出者が管理者でも本人には通知しない")
  void excludesSubmitterFromRecipients() {
    Fixture fixture = createFixture();

    Long submitterMembership = tenantMembershipId(fixture.tenantId(), fixture.userId());

    createBranchMembership(fixture.tenantId(), branchId(fixture), submitterMembership, "MANAGER");

    Long otherAdmin = createUser();

    createTenantMembership(fixture.tenantId(), otherAdmin, "HQ_ADMIN");

    submitReport(fixture);

    assertRecipients(fixture, otherAdmin);
  }

  @Test
  @DisplayName("本社管理者と支店管理者の重複通知を防止する")
  void deduplicatesHeadquartersAndBranchManager() {
    Fixture fixture = createFixture();

    Long admin = createUser();

    Long membership = createTenantMembership(fixture.tenantId(), admin, "HQ_ADMIN");

    createBranchMembership(fixture.tenantId(), branchId(fixture), membership, "MANAGER");

    submitReport(fixture);

    assertRecipients(fixture, admin);
    assertThat(countTenant(fixture.tenantId())).isEqualTo(1L);
  }

  @Test
  @DisplayName("停止中及び未認証のユーザーには通知しない")
  void excludesInactiveUsers() {
    Fixture fixture = createFixture();

    Long suspended = createUser();
    Long pending = createUser();
    Long active = createUser();

    createTenantMembership(fixture.tenantId(), suspended, "HQ_ADMIN");
    addBranchReviewer(fixture, pending, "MANAGER");
    createTenantMembership(fixture.tenantId(), active, "HQ_ADMIN");

    jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended);

    jdbc.update(
        "UPDATE users SET status = 'PENDING', email_verified_at = NULL WHERE id = ?", pending);

    submitReport(fixture);

    assertRecipients(fixture, active);
  }

  @Test
  @DisplayName("無効な会社メンバーシップを通知対象から除外する")
  void excludesInactiveTenantMembership() {
    Fixture fixture = createFixture();

    Long admin = createUser();
    Long manager = createUser();
    Long active = createUser();

    Long adminMembership = createTenantMembership(fixture.tenantId(), admin, "HQ_ADMIN");

    Long managerMembership = addBranchReviewer(fixture, manager, "MANAGER");

    createTenantMembership(fixture.tenantId(), active, "HQ_ADMIN");

    deactivateTenantMembership(adminMembership);
    deactivateTenantMembership(managerMembership);

    submitReport(fixture);

    assertRecipients(fixture, active);
  }

  @Test
  @DisplayName("無効な支店メンバーシップを通知対象から除外する")
  void excludesInactiveBranchMembership() {
    Fixture fixture = createFixture();

    Long inactiveManager = createUser();
    Long activeManager = createUser();

    Long membership = addBranchReviewer(fixture, inactiveManager, "MANAGER");

    addBranchReviewer(fixture, activeManager, "MANAGER");

    jdbc.update(
        """
        UPDATE branch_memberships
        SET status = 'INACTIVE', unassigned_at = UTC_TIMESTAMP(6)
        WHERE tenant_id = ? AND branch_id = ? AND tenant_membership_id = ?
        """,
        fixture.tenantId(),
        branchId(fixture),
        membership);

    submitReport(fixture);

    assertRecipients(fixture, activeManager);
  }

  @Test
  @DisplayName("無効な支店の管理者を通知対象から除外する")
  void excludesManagersOfInactiveBranch() {
    Fixture fixture = createFixture();

    Long manager = createUser();

    addBranchReviewer(fixture, manager, "MANAGER");

    jdbc.update(
        "UPDATE branches SET status = 'INACTIVE' WHERE tenant_id = ? AND id = ?",
        fixture.tenantId(),
        branchId(fixture));

    submitReport(fixture);

    assertRecipients(fixture);
  }

  @Test
  @DisplayName("無効な会社の管理者を通知対象から除外する")
  void excludesReviewersOfInactiveTenant() {
    Fixture fixture = createFixture();

    Long admin = createUser();
    Long manager = createUser();

    createTenantMembership(fixture.tenantId(), admin, "HQ_ADMIN");
    addBranchReviewer(fixture, manager, "MANAGER");

    jdbc.update("UPDATE tenants SET status = 'INACTIVE' WHERE id = ?", fixture.tenantId());

    submitReport(fixture);

    assertRecipients(fixture);
  }

  @Test
  @DisplayName("同一報告提出イベントを受信者ごとに一度だけ保存する")
  void deduplicatesSubmissionEvents() {
    Fixture fixture = createFixture();

    Long admin = createUser();
    Long manager = createUser();

    createTenantMembership(fixture.tenantId(), admin, "HQ_ADMIN");
    addBranchReviewer(fixture, manager, "MANAGER");

    submitReport(fixture);
    submitReport(fixture);
    submitReport(fixture);

    assertRecipients(fixture, admin, manager);
    assertThat(countTenant(fixture.tenantId())).isEqualTo(2L);
  }

  @Test
  @DisplayName("異なる報告リビジョンを別の通知イベントとして保存する")
  void distinguishesReportRevisions() {
    Fixture fixture = createFixture();

    Long admin = createUser();

    createTenantMembership(fixture.tenantId(), admin, "HQ_ADMIN");

    submitReport(fixture);

    jdbc.update(
        """
        INSERT INTO reports
          (tenant_id, assignment_id, revision_no, submitted_by, memo,
           submitted_at, created_at, updated_at)
        VALUES (?, ?, 2, ?, '再提出テスト',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        fixture.tenantId(),
        fixture.assignmentId(),
        fixture.userId());

    Long secondReportId = lastId();

    service.notifyReportSubmitted(
        fixture.tenantId(),
        branchId(fixture),
        fixture.assignmentId(),
        secondReportId,
        fixture.userId());

    assertThat(countTenant(fixture.tenantId())).isEqualTo(2L);

    assertThat(
            jdbc.queryForList(
                """
        SELECT event_key FROM notifications
        WHERE tenant_id = ? AND recipient_user_id = ?
        """,
                String.class,
                fixture.tenantId(),
                admin))
        .containsExactlyInAnyOrder(
            "REPORT_SUBMITTED:" + fixture.reportId(), "REPORT_SUBMITTED:" + secondReportId);
  }

  private void submitReport(Fixture fixture) {
    service.notifyReportSubmitted(
        fixture.tenantId(),
        branchId(fixture),
        fixture.assignmentId(),
        fixture.reportId(),
        fixture.userId());
  }

  private void assertRecipients(Fixture fixture, Long... expected) {
    assertThat(
            jdbc.queryForList(
                """
        SELECT recipient_user_id FROM notifications
        WHERE tenant_id = ?
          AND assignment_id = ?
          AND report_id = ?
          AND event_type = 'REPORT_SUBMITTED'
          AND event_key = ?
        """,
                Long.class,
                fixture.tenantId(),
                fixture.assignmentId(),
                fixture.reportId(),
                "REPORT_SUBMITTED:" + fixture.reportId()))
        .containsExactlyInAnyOrder(expected);

    assertThat(countTenant(fixture.tenantId())).isEqualTo((long) expected.length);
  }

  private Long branchId(Fixture fixture) {
    return jdbc.queryForObject(
        "SELECT branch_id FROM task_assignments WHERE tenant_id = ? AND id = ?",
        Long.class,
        fixture.tenantId(),
        fixture.assignmentId());
  }

  private Long tenantMembershipId(Long tenantId, Long userId) {
    return jdbc.queryForObject(
        "SELECT id FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?",
        Long.class,
        tenantId,
        userId);
  }

  private Long createTenantMembership(Long tenantId, Long userId, String role) {

    jdbc.update(
        """
        INSERT INTO tenant_memberships
          (tenant_id, user_id, role, status, joined_at, created_at, updated_at)
        VALUES (?, ?, ?, 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId,
        role);

    return lastId();
  }

  private void createBranchMembership(
      Long tenantId, Long branchId, Long membershipId, String role) {

    jdbc.update(
        """
        INSERT INTO branch_memberships
          (tenant_id, branch_id, tenant_membership_id, role, status,
           assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        branchId,
        membershipId,
        role);
  }

  private Long addBranchReviewer(Fixture fixture, Long userId, String role) {

    Long membership = createTenantMembership(fixture.tenantId(), userId, "MEMBER");

    createBranchMembership(fixture.tenantId(), branchId(fixture), membership, role);

    return membership;
  }

  private Long createAdditionalBranch(Long tenantId) {
    jdbc.update(
        """
        INSERT INTO branches
          (tenant_id, name, status, created_at, updated_at)
        VALUES (?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        "reviewer-branch-" + UUID.randomUUID());

    return lastId();
  }

  private void deactivateTenantMembership(Long membershipId) {
    jdbc.update(
        """
        UPDATE tenant_memberships
        SET status = 'INACTIVE', ended_at = UTC_TIMESTAMP(6)
        WHERE id = ?
        """,
        membershipId);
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
