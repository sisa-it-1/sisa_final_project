package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.dto.response.MyTenantsResponse;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TenantMembershipRepository extends JpaRepository<TenantMembership, Long> {
  Optional<TenantMembership> findByTenantIdAndUserId(Long tenantId, Long userId);

  Optional<TenantMembership> findByTenantIdAndId(Long tenantId, Long id);

  @Query(
      """
      SELECT m
      FROM TenantMembership m, Tenant t
      WHERE m.tenantId = t.id
        AND m.userId = :userId
        AND m.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
        AND t.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
      ORDER BY m.tenantId
      """)
  List<TenantMembership> findActiveByUserId(@Param("userId") Long userId);

  @Query(
      """
      SELECT new com.sisa.domain.organization.dto.response.MyTenantsResponse$Item(
          t.id, t.name, m.id, m.role)
      FROM TenantMembership m, Tenant t
      WHERE m.tenantId = t.id
        AND m.userId = :userId
        AND m.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
        AND t.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
      ORDER BY t.id
      """)
  List<MyTenantsResponse.Item> findActiveTenantSummariesByUserId(@Param("userId") Long userId);

  long countByTenantIdAndStatusAndRole(Long tenantId, MembershipStatus status, TenantRole role);
}
