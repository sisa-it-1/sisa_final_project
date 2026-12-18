package com.sisa.domain.organization.service;

import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.dto.response.TenantResponse;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.event.TenantCreatedEvent;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TenantService {
  private final UserRepository userRepository;
  private final TenantRepository tenantRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final MembershipAccess membershipAccess;
  private final ApplicationEventPublisher eventPublisher;

  @Transactional
  public Tenant create(Long userId, String name) {
    User creator =
        userRepository
            .findByIdForUpdate(userId)
            .filter(User::isActive)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.FORBIDDEN));

    if (!tenantMembershipRepository.findActiveByUserId(creator.getId()).isEmpty()) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }

    Tenant tenant = tenantRepository.save(Tenant.create(name));

    TenantMembership membership =
        TenantMembership.join(
            tenant.getId(),
            creator.getId(),
            TenantRole.HQ_ADMIN,
            LocalDateTime.now(ZoneOffset.UTC));

    tenantMembershipRepository.save(membership);
    eventPublisher.publishEvent(new TenantCreatedEvent(tenant.getId()));

    return tenant;
  }

  @Transactional(readOnly = true)
  public TenantResponse getCurrent(Long userId, Long tenantId) {
    membershipAccess.requireTenant(userId, tenantId);
    return toResponse(findActiveTenant(tenantId));
  }

  @Transactional
  public TenantResponse renameCurrent(Long userId, Long tenantId, String name) {
    membershipAccess.requireTenant(userId, tenantId);

    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenantId, userId)
            .filter(found -> found.getStatus() == MembershipStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
    if (membership.getRole() != TenantRole.HQ_ADMIN) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }

    Tenant tenant = findActiveTenant(tenantId);
    tenant.rename(name);
    return toResponse(tenant);
  }

  private Tenant findActiveTenant(Long tenantId) {
    return tenantRepository
        .findByIdAndStatus(tenantId, OrganizationStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.NOT_FOUND));
  }

  private TenantResponse toResponse(Tenant tenant) {
    return new TenantResponse(tenant.getId().toString(), tenant.getName(), tenant.getStatus());
  }
}
