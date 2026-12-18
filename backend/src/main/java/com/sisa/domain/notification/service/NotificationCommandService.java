package com.sisa.domain.notification.service;

import com.sisa.domain.notification.dto.response.NotificationReadResponse;
import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.error.NotificationErrorCode;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 알림 상태 변경을 담당하는 Service. */
@Service
@RequiredArgsConstructor
public class NotificationCommandService {

  private final NotificationRepository notificationRepository;
  private final MembershipAccess membershipAccess;

  /** NTF-API-02: 본인의 알림을 읽음 처리한다. */
  @Transactional
  public NotificationReadResponse markAsRead(AuthenticatedUser principal, Long notificationId) {

    Objects.requireNonNull(principal, "Authenticated user must not be null.");

    if (notificationId == null || notificationId <= 0) {
      throw new BusinessException(NotificationErrorCode.NTF_NOT_FOUND);
    }

    Long tenantId = principal.requireTenantId();

    membershipAccess.requireTenant(principal.userId(), tenantId);

    Notification notification =
        notificationRepository
            .findForUpdateByTenantIdAndRecipientUserIdAndId(
                tenantId, principal.userId(), notificationId)
            .orElseThrow(() -> new BusinessException(NotificationErrorCode.NTF_NOT_FOUND));

    notification.markAsRead(
        LocalDateTime.now(Clock.system(ZoneOffset.UTC)).truncatedTo(ChronoUnit.MICROS));

    return NotificationReadResponse.from(notification);
  }
}
