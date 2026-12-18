package com.sisa.domain.notification.service;

import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.entity.NotificationEventType;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class NotificationCreationService {

  private final NotificationRepository notificationRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final UserRepository userRepository;

  /** 담당자 변경 알림 */
  public void notifyTaskAssigned(
      Long tenantId, Long recipientUserId, Long assignmentId, Long version) {

    if (tenantId == null || recipientUserId == null || assignmentId == null || version == null) {
      return;
    }

    String eventKey = "TASK_ASSIGNED:" + assignmentId + ":" + version;

    createIfAbsent(
        tenantId,
        recipientUserId,
        assignmentId,
        null,
        NotificationEventType.TASK_ASSIGNED,
        eventKey,
        "새 업무가 배정되었습니다.");
  }

  /** 보고서 제출 알림: HQ_ADMIN 및 해당 지점 MANAGER */
  public void notifyReportSubmitted(
      Long tenantId, Long branchId, Long assignmentId, Long reportId) {

    if (tenantId == null || branchId == null || assignmentId == null || reportId == null) {
      return;
    }

    Set<Long> recipients = new LinkedHashSet<>();

    List<TenantMembership> hqAdmins =
        tenantMembershipRepository.findByTenantIdAndStatusAndRole(
            tenantId, MembershipStatus.ACTIVE, TenantRole.HQ_ADMIN);

    List<TenantMembership> branchManagers =
        tenantMembershipRepository.findActiveBranchReviewers(tenantId, branchId);

    hqAdmins.forEach(membership -> recipients.add(membership.getUserId()));
    branchManagers.forEach(membership -> recipients.add(membership.getUserId()));

    String eventKey = "REPORT_SUBMITTED:" + reportId;

    for (Long recipientUserId : recipients) {
      createIfAbsent(
          tenantId,
          recipientUserId,
          assignmentId,
          reportId,
          NotificationEventType.REPORT_SUBMITTED,
          eventKey,
          "검토할 업무 보고서가 제출되었습니다.");
    }
  }

  /** 보고서 승인 또는 반려 알림 */
  public void notifyReportReviewed(
      Long tenantId,
      Long recipientUserId,
      Long assignmentId,
      Long reportId,
      NotificationEventType eventType) {

    if (eventType != NotificationEventType.REPORT_APPROVED
        && eventType != NotificationEventType.REPORT_REJECTED) {
      throw new IllegalArgumentException("Invalid report review notification event type.");
    }

    String eventKey = eventType.name() + ":" + reportId;

    String message =
        eventType == NotificationEventType.REPORT_APPROVED
            ? "제출한 업무 보고서가 승인되었습니다."
            : "제출한 업무 보고서가 반려되었습니다.";

    createIfAbsent(tenantId, recipientUserId, assignmentId, reportId, eventType, eventKey, message);
  }

  private void createIfAbsent(
      Long tenantId,
      Long recipientUserId,
      Long assignmentId,
      Long reportId,
      NotificationEventType eventType,
      String eventKey,
      String message) {

    if (tenantId == null || recipientUserId == null || assignmentId == null) {
      return;
    }

    boolean activeUser =
        userRepository.findById(recipientUserId).filter(User::isActive).isPresent();

    if (!activeUser) {
      return;
    }

    boolean alreadyExists =
        notificationRepository.existsByTenantIdAndRecipientUserIdAndEventKey(
            tenantId, recipientUserId, eventKey);

    if (alreadyExists) {
      return;
    }

    Notification notification =
        Notification.create(
            tenantId, recipientUserId, assignmentId, reportId, eventType, eventKey, message);

    notificationRepository.save(notification);
  }
}
