package com.sisa.domain.organization.service;

import com.sisa.domain.organization.dto.response.MyTenantsResponse;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MembershipQueryService {
  private final TenantMembershipRepository tenantMembershipRepository;

  @Transactional(readOnly = true)
  public MyTenantsResponse findMyTenants(Long userId) {
    return new MyTenantsResponse(
        tenantMembershipRepository.findActiveTenantSummariesByUserId(userId));
  }
}
