package com.sisa.domain.organization.repository;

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

  long countByTenantIdAndStatusAndRole(Long tenantId, MembershipStatus status, TenantRole role);

  /** 특정 지점의 활성 MANAGER 멤버십 조회. 조회 결과의 userId를 알림 수신자로 사용한다. */
  @Query(
      """
    SELECT DISTINCT tm
    FROM TenantMembership tm
    JOIN BranchMembership bm
      ON bm.tenantId = tm.tenantId
     AND bm.tenantMembershipId = tm.id
    WHERE tm.tenantId = :tenantId
      AND tm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
      AND bm.branchId = :branchId
      AND bm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
      AND bm.role = com.sisa.domain.organization.entity.BranchRole.MANAGER
    """)
  List<TenantMembership> findActiveBranchReviewers(
      @Param("tenantId") Long tenantId, @Param("branchId") Long branchId);

  /** 테넌트의 활성 HQ_ADMIN 멤버십 조회. */
  List<TenantMembership> findByTenantIdAndStatusAndRole(
      Long tenantId, MembershipStatus status, TenantRole role);
}
