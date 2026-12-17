package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantMembershipRepository extends JpaRepository<TenantMembership, Long> {

  List<TenantMembership> findAllByUser_IdAndStatus(Long userId, OrganizationStatus status);

  List<TenantMembership> findAllByUser_IdAndTenantIdAndStatus(
      Long userId, Long tenantId, OrganizationStatus status);
}
