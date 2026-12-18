package com.sisa.domain.notification.service;

import com.sisa.domain.notification.dto.response.NotificationPageResponse;
import com.sisa.domain.notification.dto.response.NotificationSummary;
import com.sisa.domain.notification.error.NotificationErrorCode;
import com.sisa.domain.notification.repository.NotificationRepository;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 현재 사용자의 알림 조회를 담당하는 Service. */
@Service
@RequiredArgsConstructor
public class NotificationQueryService {

  private final NotificationRepository notificationRepository;
  private final MembershipAccess membershipAccess;

  /** NTF-API-01: 현재 사용자의 알림 목록을 페이지 단위로 조회한다. */
  @Transactional(readOnly = true)
  public NotificationPageResponse getNotifications(
      AuthenticatedUser principal, boolean unreadOnly, int page, int size) {

    Objects.requireNonNull(principal, "Authenticated user must not be null.");

    if (page < 0 || size < 1 || size > 100) {
      throw new BusinessException(NotificationErrorCode.NTF_INVALID_PAGE);
    }

    Long tenantId = principal.requireTenantId();
    Long recipientUserId = principal.userId();

    membershipAccess.requireTenant(recipientUserId, tenantId);

    Page<NotificationSummary> result =
        notificationRepository
            .findNotifications(tenantId, recipientUserId, unreadOnly, PageRequest.of(page, size))
            .map(NotificationSummary::from);

    return NotificationPageResponse.from(result);
  }
}
