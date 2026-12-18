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
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 業務及び報告イベントに対応する通知を生成する。 */
@Service
@RequiredArgsConstructor
@Transactional
public class NotificationCreationService {

  private final NotificationRepository notificationRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final UserRepository userRepository;

  /** 業務担当者への割当通知を生成する。 */
  public void notifyTaskAssigned(
      Long tenantId, Long recipientUserId, Long assignmentId, Long version) {

    requirePositiveId(tenantId, "tenantId");
    requirePositiveId(recipientUserId, "recipientUserId");
    requirePositiveId(assignmentId, "assignmentId");

    if (version == null || version < 0) {
      throw new IllegalArgumentException("Invalid assignment version.");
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

  /** 報告提出者を除く本社管理者及び対象支店の管理者に通知する。 */
  public void notifyReportSubmitted(
      Long tenantId, Long branchId, Long assignmentId, Long reportId, Long submitterUserId) {

    requirePositiveId(tenantId, "tenantId");
    requirePositiveId(branchId, "branchId");
    requirePositiveId(assignmentId, "assignmentId");
    requirePositiveId(reportId, "reportId");
    requirePositiveId(submitterUserId, "submitterUserId");

    Set<Long> recipients = new TreeSet<>();

    List<TenantMembership> hqAdmins =
        tenantMembershipRepository.findByTenantIdAndStatusAndRole(
            tenantId, MembershipStatus.ACTIVE, TenantRole.HQ_ADMIN);

    List<TenantMembership> branchManagers =
        tenantMembershipRepository.findActiveBranchReviewers(tenantId, branchId);

    hqAdmins.forEach(membership -> recipients.add(membership.getUserId()));
    branchManagers.forEach(membership -> recipients.add(membership.getUserId()));

    recipients.remove(submitterUserId);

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

  /** 報告提出者に承認又は差戻しの結果を通知する。 */
  public void notifyReportReviewed(
      Long tenantId,
      Long recipientUserId,
      Long assignmentId,
      Long reportId,
      NotificationEventType eventType) {

    requirePositiveId(tenantId, "tenantId");
    requirePositiveId(recipientUserId, "recipientUserId");
    requirePositiveId(assignmentId, "assignmentId");
    requirePositiveId(reportId, "reportId");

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

  /** 有効な受信者に対して通知を原子的に登録する。 */
  private void createIfAbsent(
      Long tenantId,
      Long recipientUserId,
      Long assignmentId,
      Long reportId,
      NotificationEventType eventType,
      String eventKey,
      String message) {

    Notification notification =
        Notification.create(
            tenantId, recipientUserId, assignmentId, reportId, eventType, eventKey, message);

    if (!isActiveRecipient(tenantId, recipientUserId)) {
      return;
    }

    notificationRepository.insertIfAbsent(
        notification.getTenantId(),
        notification.getRecipientUserId(),
        notification.getAssignmentId(),
        notification.getReportId(),
        notification.getEventType().name(),
        notification.getEventKey(),
        notification.getMessage());
  }

  /** 有効なユーザー及び対象会社の有効なメンバーシップを確認する。 */
  private boolean isActiveRecipient(Long tenantId, Long recipientUserId) {
    boolean activeUser =
        userRepository.findById(recipientUserId).filter(User::isActive).isPresent();

    if (!activeUser) {
      return false;
    }

    return tenantMembershipRepository.findActiveByUserId(recipientUserId).stream()
        .anyMatch(membership -> Objects.equals(tenantId, membership.getTenantId()));
  }

  private static void requirePositiveId(Long value, String name) {
    if (value == null || value <= 0) {
      throw new IllegalArgumentException("Invalid " + name + ".");
    }
  }
}
