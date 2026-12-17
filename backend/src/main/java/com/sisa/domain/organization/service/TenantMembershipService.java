package com.sisa.domain.organization.service;

import com.sisa.domain.organization.dto.TenantMembershipResponse;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.global.security.AuthenticatedUser;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TenantMembershipService {

  private final TenantMembershipRepository tenantMembershipRepository;
  private final TenantRepository tenantRepository;

  public List<TenantMembershipResponse> getMyMemberships(AuthenticatedUser principal) {
    return tenantMembershipRepository
        .findAllByUser_IdAndStatus(principal.userId(), OrganizationStatus.ACTIVE)
        .stream()
        .map(
            membership ->
                tenantRepository
                    .findByIdAndStatus(membership.getTenantId(), OrganizationStatus.ACTIVE)
                    .map(
                        tenant ->
                            new TenantMembershipResponse(
                                tenant.getId(), tenant.getName(), membership.getRole()))
                    .orElse(null))
        .filter(java.util.Objects::nonNull)
        .toList();
  }
}
