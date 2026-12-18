package com.sisa.domain.organization.access;

public interface MembershipAccess {

  void requireTenant(Long userId, Long tenantId);

  void requireBranch(Long userId, Long tenantId, Long branchId, BranchAction action);

  boolean canAccessBranch(Long userId, Long tenantId, Long branchId, BranchAction action);
}
