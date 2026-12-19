package com.sisa.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NotificationCreationServiceTest {

  private static final Long TENANT = 1L;
  private static final Long BRANCH = 2L;
  private static final Long ASSIGNMENT = 3L;
  private static final Long REPORT = 4L;
  private static final Long RECIPIENT = 10L;
  private static final Long SUBMITTER = 20L;

  @Mock private NotificationRepository notificationRepository;
  @Mock private TenantMembershipRepository tenantMembershipRepository;
  @Mock private UserRepository userRepository;

  @InjectMocks private NotificationCreationService service;

  @Test
  @DisplayName("業務割当通知を原子的に登録する")
  void createsAssignmentNotification() {
    activeRecipient(RECIPIENT);

    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 1L);

    verifyAssignment(RECIPIENT, 1L);
    verifyNoMoreInteractions(notificationRepository);
  }

  @Test
  @DisplayName("初期バージョン0の割当通知を許可する")
  void acceptsInitialVersion() {
    activeRecipient(RECIPIENT);

    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 0L);

    verifyAssignment(RECIPIENT, 0L);
  }

  @Test
  @DisplayName("割当バージョンごとに異なるイベントキーを使用する")
  void distinguishesAssignmentVersions() {
    activeRecipient(RECIPIENT);

    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 1L);
    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 2L);

    verifyAssignment(RECIPIENT, 1L);
    verifyAssignment(RECIPIENT, 2L);
    verifyNoMoreInteractions(notificationRepository);
  }

  @Test
  @DisplayName("存在しないユーザーには通知しない")
  void excludesMissingUser() {
    when(userRepository.findById(RECIPIENT)).thenReturn(Optional.empty());

    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 1L);

    verifyNoInteractions(notificationRepository, tenantMembershipRepository);
  }

  @Test
  @DisplayName("無効なユーザーには通知しない")
  void excludesInactiveUser() {
    User user = mock(User.class);
    when(user.isActive()).thenReturn(false);
    when(userRepository.findById(RECIPIENT)).thenReturn(Optional.of(user));

    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 1L);

    verifyNoInteractions(notificationRepository, tenantMembershipRepository);
  }

  @Test
  @DisplayName("有効な所属がないユーザーには通知しない")
  void excludesMissingActiveMembership() {
    activeUser(RECIPIENT);
    when(tenantMembershipRepository.findActiveByUserId(RECIPIENT)).thenReturn(List.of());

    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 1L);

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("他社の所属だけでは通知しない")
  void excludesOtherTenantMembership() {
    activeUser(RECIPIENT);
    TenantMembership other = mock(TenantMembership.class);
    when(other.getTenantId()).thenReturn(99L);
    when(tenantMembershipRepository.findActiveByUserId(RECIPIENT)).thenReturn(List.of(other));

    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 1L);

    verifyNoInteractions(notificationRepository);
  }

  @Test
  @DisplayName("複数の所属があっても対象会社の有効な所属を許可する")
  void acceptsMatchingTenantAmongMultipleMemberships() {
    activeUser(RECIPIENT);
    TenantMembership other = mock(TenantMembership.class);
    TenantMembership own = mock(TenantMembership.class);
    when(other.getTenantId()).thenReturn(99L);
    when(own.getTenantId()).thenReturn(TENANT);
    when(tenantMembershipRepository.findActiveByUserId(RECIPIENT)).thenReturn(List.of(other, own));

    service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, 1L);

    verifyAssignment(RECIPIENT, 1L);
  }

  @Test
  @DisplayName("本社管理者に報告提出通知を登録する")
  void notifiesHeadquartersAdmin() {
    activeRecipient(RECIPIENT);
    reviewers(List.of(reviewer(RECIPIENT)), List.of());

    submit();

    verifySubmission(RECIPIENT);
  }

  @Test
  @DisplayName("対象支店の管理者に報告提出通知を登録する")
  void notifiesBranchManager() {
    activeRecipient(RECIPIENT);
    reviewers(List.of(), List.of(reviewer(RECIPIENT)));

    submit();

    verifySubmission(RECIPIENT);
  }

  @Test
  @DisplayName("本社管理者と支店管理者が重複しても一度だけ通知する")
  void deduplicatesReviewers() {
    activeRecipient(RECIPIENT);
    reviewers(List.of(reviewer(RECIPIENT)), List.of(reviewer(RECIPIENT)));

    submit();

    verifySubmission(RECIPIENT);
    verifyNoMoreInteractions(notificationRepository);
  }

  @Test
  @DisplayName("報告提出者本人を通知対象から除外する")
  void excludesSubmitter() {
    reviewers(List.of(reviewer(SUBMITTER)), List.of(reviewer(SUBMITTER)));

    submit();

    verifyNoInteractions(notificationRepository, userRepository);
  }

  @Test
  @DisplayName("通知対象者がいない場合は登録しない")
  void handlesEmptyReviewers() {
    reviewers(List.of(), List.of());

    submit();

    verifyNoInteractions(notificationRepository, userRepository);
  }

  @Test
  @DisplayName("受信者IDの昇順で通知を登録する")
  void insertsRecipientsInDeterministicOrder() {
    activeRecipient(10L);
    activeRecipient(30L);

    reviewers(List.of(reviewer(30L)), List.of(reviewer(10L)));

    submit();

    InOrder order = inOrder(notificationRepository);

    order
        .verify(notificationRepository)
        .insertIfAbsent(
            TENANT,
            10L,
            ASSIGNMENT,
            REPORT,
            "REPORT_SUBMITTED",
            "REPORT_SUBMITTED:4",
            "검토할 업무 보고서가 제출되었습니다.");

    order
        .verify(notificationRepository)
        .insertIfAbsent(
            TENANT,
            30L,
            ASSIGNMENT,
            REPORT,
            "REPORT_SUBMITTED",
            "REPORT_SUBMITTED:4",
            "검토할 업무 보고서가 제출되었습니다.");

    order.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName("報告承認通知を登録する")
  void createsApprovalNotification() {
    activeRecipient(RECIPIENT);

    service.notifyReportReviewed(
        TENANT, RECIPIENT, ASSIGNMENT, REPORT, NotificationEventType.REPORT_APPROVED);

    verify(notificationRepository)
        .insertIfAbsent(
            TENANT,
            RECIPIENT,
            ASSIGNMENT,
            REPORT,
            "REPORT_APPROVED",
            "REPORT_APPROVED:4",
            "제출한 업무 보고서가 승인되었습니다.");
  }

  @Test
  @DisplayName("報告差戻し通知を登録する")
  void createsRejectionNotification() {
    activeRecipient(RECIPIENT);

    service.notifyReportReviewed(
        TENANT, RECIPIENT, ASSIGNMENT, REPORT, NotificationEventType.REPORT_REJECTED);

    verify(notificationRepository)
        .insertIfAbsent(
            TENANT,
            RECIPIENT,
            ASSIGNMENT,
            REPORT,
            "REPORT_REJECTED",
            "REPORT_REJECTED:4",
            "제출한 업무 보고서가 반려되었습니다.");
  }

  @Test
  @DisplayName("会社IDのnullを拒否する")
  void rejectsNullTenant() {
    assertThatThrownBy(() -> service.notifyTaskAssigned(null, RECIPIENT, ASSIGNMENT, 1L))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoDependencies();
  }

  @Test
  @DisplayName("受信者IDの0を拒否する")
  void rejectsZeroRecipient() {
    assertThatThrownBy(() -> service.notifyTaskAssigned(TENANT, 0L, ASSIGNMENT, 1L))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoDependencies();
  }

  @Test
  @DisplayName("負の業務割当IDを拒否する")
  void rejectsNegativeAssignment() {
    assertThatThrownBy(() -> service.notifyTaskAssigned(TENANT, RECIPIENT, -1L, 1L))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoDependencies();
  }

  @Test
  @DisplayName("バージョンのnullを拒否する")
  void rejectsNullVersion() {
    assertThatThrownBy(() -> service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, null))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoDependencies();
  }

  @Test
  @DisplayName("負のバージョンを拒否する")
  void rejectsNegativeVersion() {
    assertThatThrownBy(() -> service.notifyTaskAssigned(TENANT, RECIPIENT, ASSIGNMENT, -1L))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoDependencies();
  }

  @Test
  @DisplayName("報告提出者IDのnullを拒否する")
  void rejectsNullSubmitter() {
    assertThatThrownBy(
            () -> service.notifyReportSubmitted(TENANT, BRANCH, ASSIGNMENT, REPORT, null))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoDependencies();
  }

  @Test
  @DisplayName("報告IDのnullを拒否する")
  void rejectsNullReport() {
    assertThatThrownBy(
            () ->
                service.notifyReportReviewed(
                    TENANT, RECIPIENT, ASSIGNMENT, null, NotificationEventType.REPORT_APPROVED))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoDependencies();
  }

  @Test
  @DisplayName("不正な報告レビューイベント種別を拒否する")
  void rejectsInvalidReviewEvents() {
    for (NotificationEventType event :
        new NotificationEventType[] {
          null, NotificationEventType.TASK_ASSIGNED, NotificationEventType.REPORT_SUBMITTED
        }) {
      assertThatThrownBy(
              () -> service.notifyReportReviewed(TENANT, RECIPIENT, ASSIGNMENT, REPORT, event))
          .isInstanceOf(IllegalArgumentException.class);
    }

    verifyNoDependencies();
  }

  private void activeUser(Long userId) {
    User user = mock(User.class);
    when(user.isActive()).thenReturn(true);
    when(userRepository.findById(userId)).thenReturn(Optional.of(user));
  }

  private void activeRecipient(Long userId) {
    activeUser(userId);
    TenantMembership membership = mock(TenantMembership.class);
    when(membership.getTenantId()).thenReturn(TENANT);
    when(tenantMembershipRepository.findActiveByUserId(userId)).thenReturn(List.of(membership));
  }

  private TenantMembership reviewer(Long userId) {
    TenantMembership membership = mock(TenantMembership.class);
    when(membership.getUserId()).thenReturn(userId);
    return membership;
  }

  private void reviewers(List<TenantMembership> hq, List<TenantMembership> branch) {
    when(tenantMembershipRepository.findByTenantIdAndStatusAndRole(
            TENANT, MembershipStatus.ACTIVE, TenantRole.HQ_ADMIN))
        .thenReturn(hq);

    when(tenantMembershipRepository.findActiveBranchReviewers(TENANT, BRANCH)).thenReturn(branch);
  }

  private void submit() {
    service.notifyReportSubmitted(TENANT, BRANCH, ASSIGNMENT, REPORT, SUBMITTER);
  }

  private void verifyAssignment(Long recipient, Long version) {
    verify(notificationRepository)
        .insertIfAbsent(
            TENANT,
            recipient,
            ASSIGNMENT,
            null,
            "TASK_ASSIGNED",
            "TASK_ASSIGNED:3:" + version,
            "새 업무가 배정되었습니다.");
  }

  private void verifySubmission(Long recipient) {
    verify(notificationRepository)
        .insertIfAbsent(
            TENANT,
            recipient,
            ASSIGNMENT,
            REPORT,
            "REPORT_SUBMITTED",
            "REPORT_SUBMITTED:4",
            "검토할 업무 보고서가 제출되었습니다.");
  }

  private void verifyNoDependencies() {
    verifyNoInteractions(notificationRepository, tenantMembershipRepository, userRepository);
  }
}
