package com.sisa.domain.notification.service;

import com.sisa.domain.notification.dto.response.NotificationReadResponse;
import com.sisa.domain.notification.entity.Notification;
import com.sisa.domain.notification.error.NotificationErrorCode;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 알림 상태 변경을 담당하는 Service. */
@Service
@RequiredArgsConstructor
public class NotificationCommandService {

  private final NotificationRepository notificationRepository;

  /** NTF-API-02: 본인의 알림을 읽음 처리한다. */
  @Transactional
  public NotificationReadResponse markAsRead(AuthenticatedUser principal, Long notificationId) {

    if (principal == null || notificationId == null || notificationId <= 0) {
      throw new BusinessException(NotificationErrorCode.NTF_NOT_FOUND);
    }

    Long tenantId = principal.requireTenantId();

    Notification notification =
        notificationRepository
            .findByTenantIdAndRecipientUserIdAndId(tenantId, principal.userId(), notificationId)
            .orElseThrow(() -> new BusinessException(NotificationErrorCode.NTF_NOT_FOUND));

    notification.markAsRead(LocalDateTime.now(Clock.system(ZoneOffset.UTC)));

    return NotificationReadResponse.from(notification);
  }
}
