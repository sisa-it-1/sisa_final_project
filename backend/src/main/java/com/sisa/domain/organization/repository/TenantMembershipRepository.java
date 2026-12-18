package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.dto.response.MyTenantsResponse;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

  Page<TenantMembership> findByTenantIdAndStatus(
      Long tenantId, MembershipStatus status, Pageable pageable);

  @Query(
      value =
          """
          SELECT m
          FROM TenantMembership m
          WHERE m.tenantId = :tenantId
            AND m.status = :status
            AND EXISTS (
              SELECT 1
              FROM BranchMembership bm
              WHERE bm.tenantId = m.tenantId
                AND bm.tenantMembershipId = m.id
                AND bm.branchId = :branchId
                AND bm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
            )
          ORDER BY m.id ASC
          """,
      countQuery =
          """
          SELECT COUNT(m)
          FROM TenantMembership m
          WHERE m.tenantId = :tenantId
            AND m.status = :status
            AND EXISTS (
              SELECT 1
              FROM BranchMembership bm
              WHERE bm.tenantId = m.tenantId
                AND bm.tenantMembershipId = m.id
                AND bm.branchId = :branchId
                AND bm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
            )
          """)
  Page<TenantMembership> findByTenantIdAndStatusAndActiveBranchAssignment(
      @Param("tenantId") Long tenantId,
      @Param("status") MembershipStatus status,
      @Param("branchId") Long branchId,
      Pageable pageable);

  /** 指定された有効な支店の有効な管理者を取得する。 */
  @Query(
      """
      SELECT DISTINCT tm
      FROM TenantMembership tm, BranchMembership bm, Branch b, Tenant t
      WHERE tm.tenantId = :tenantId
        AND tm.tenantId = t.id
        AND tm.tenantId = bm.tenantId
        AND tm.id = bm.tenantMembershipId
        AND bm.tenantId = b.tenantId
        AND bm.branchId = b.id
        AND bm.branchId = :branchId
        AND tm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
        AND bm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
        AND bm.role = com.sisa.domain.organization.entity.BranchRole.MANAGER
        AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
        AND t.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
      ORDER BY tm.userId ASC
      """)
  List<TenantMembership> findActiveBranchReviewers(
      @Param("tenantId") Long tenantId, @Param("branchId") Long branchId);

  /** 有効な会社の指定された状態及び役割のメンバーシップを取得する。 */
  @Query(
      """
      SELECT tm
      FROM TenantMembership tm, Tenant t
      WHERE tm.tenantId = :tenantId
        AND tm.tenantId = t.id
        AND tm.status = :status
        AND tm.role = :role
        AND t.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
      ORDER BY tm.userId ASC
      """)
  List<TenantMembership> findByTenantIdAndStatusAndRole(
      @Param("tenantId") Long tenantId,
      @Param("status") MembershipStatus status,
      @Param("role") TenantRole role);
}
