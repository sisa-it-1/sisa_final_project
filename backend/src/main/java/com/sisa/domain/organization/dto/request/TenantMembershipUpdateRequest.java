package com.sisa.domain.organization.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantRole;
import jakarta.validation.constraints.AssertTrue;

public record TenantMembershipUpdateRequest(TenantRole role, MembershipStatus status) {
  @JsonIgnore
  @AssertTrue(message = "Provide a role or status.") public boolean isChangeRequested() {
    return role != null || status != null;
  }
}
