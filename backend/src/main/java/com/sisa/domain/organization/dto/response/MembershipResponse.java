package com.sisa.domain.organization.dto.response;

import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantRole;
import java.util.List;

public record MembershipResponse(
    String id,
    String userId,
    String displayName,
    TenantRole role,
    MembershipStatus status,
    List<BranchItem> branches) {

  public record BranchItem(String branchId, BranchRole role, MembershipStatus status) {}
}
