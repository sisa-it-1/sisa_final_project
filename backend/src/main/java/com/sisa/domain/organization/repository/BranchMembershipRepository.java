package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.MembershipStatus;
import java.util.List;
import java.util.Optional;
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
      FROM BranchMembership m, Branch b
      WHERE m.tenantId = b.tenantId
        AND m.branchId = b.id
        AND m.tenantId = :tenantId
        AND m.tenantMembershipId = :membershipId
        AND m.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
        AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
      ORDER BY b.id
      """)
  List<Branch> findActiveBranches(
      @Param("tenantId") Long tenantId, @Param("membershipId") Long membershipId);
}
