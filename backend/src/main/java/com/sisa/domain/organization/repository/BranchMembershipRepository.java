package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.MembershipStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BranchMembershipRepository extends JpaRepository<BranchMembership, Long> {
  Optional<BranchMembership> findByTenantIdAndBranchIdAndTenantMembershipId(
      Long tenantId, Long branchId, Long tenantMembershipId);

  List<BranchMembership> findByTenantIdAndTenantMembershipIdAndStatus(
      Long tenantId, Long tenantMembershipId, MembershipStatus status);

  @Query(
      """
      SELECT b
      FROM BranchMembership m, Branch b,
           TenantMembership tm, Tenant t
      WHERE m.tenantId = b.tenantId
        AND m.branchId = b.id
        AND m.tenantId = tm.tenantId
        AND m.tenantMembershipId = tm.id
        AND m.tenantId = t.id
        AND m.tenantId = :tenantId
        AND m.tenantMembershipId = :membershipId
        AND m.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
        AND tm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
        AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
        AND t.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
      ORDER BY b.id
      """)
  List<Branch> findActiveBranches(
      @Param("tenantId") Long tenantId, @Param("membershipId") Long membershipId);

  @Query(
      value =
          """
          SELECT b
          FROM BranchMembership m, Branch b,
               TenantMembership tm, Tenant t
          WHERE m.tenantId = b.tenantId
            AND m.branchId = b.id
            AND m.tenantId = tm.tenantId
            AND m.tenantMembershipId = tm.id
            AND m.tenantId = t.id
            AND m.tenantId = :tenantId
            AND m.tenantMembershipId = :membershipId
            AND m.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
            AND tm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
            AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
            AND t.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
          ORDER BY b.id ASC
          """,
      countQuery =
          """
          SELECT COUNT(b)
          FROM BranchMembership m, Branch b,
               TenantMembership tm, Tenant t
          WHERE m.tenantId = b.tenantId
            AND m.branchId = b.id
            AND m.tenantId = tm.tenantId
            AND m.tenantMembershipId = tm.id
            AND m.tenantId = t.id
            AND m.tenantId = :tenantId
            AND m.tenantMembershipId = :membershipId
            AND m.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
            AND tm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
            AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
            AND t.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
          """)
  Page<Branch> findActiveBranchesPage(
      @Param("tenantId") Long tenantId,
      @Param("membershipId") Long membershipId,
      Pageable pageable);

  @Query(
      """
      SELECT bm
      FROM BranchMembership bm, Branch b
      WHERE bm.tenantId = :tenantId
        AND bm.tenantMembershipId IN :membershipIds
        AND bm.tenantId = b.tenantId
        AND bm.branchId = b.id
        AND bm.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
        AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
        AND (:branchId IS NULL OR bm.branchId = :branchId)
      ORDER BY bm.branchId ASC
      """)
  List<BranchMembership> findVisibleAssignments(
      @Param("tenantId") Long tenantId,
      @Param("membershipIds") List<Long> membershipIds,
      @Param("branchId") Long branchId);
}
