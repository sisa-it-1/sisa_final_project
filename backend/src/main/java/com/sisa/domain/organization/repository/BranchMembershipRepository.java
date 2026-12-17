package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchMembershipStatus;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BranchMembershipRepository extends JpaRepository<BranchMembership, Long> {

  List<BranchMembership> findAllByTenantMembershipIdAndStatus(
      Long tenantMembershipId, BranchMembershipStatus status);

  List<BranchMembership> findAllByTenantMembershipIdAndTenantIdAndBranchIdAndStatus(
      Long tenantMembershipId, Long tenantId, Long branchId, BranchMembershipStatus status);

  List<BranchMembership> findAllByTenantMembershipIdAndTenantIdAndStatus(
      Long tenantMembershipId, Long tenantId, BranchMembershipStatus status);
}
