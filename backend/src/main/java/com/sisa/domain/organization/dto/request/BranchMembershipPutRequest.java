package com.sisa.domain.organization.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.MembershipStatus;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;

public record BranchMembershipPutRequest(BranchRole role, @NotNull MembershipStatus status) {
  @JsonIgnore
  @AssertTrue(message = "An active assignment requires a branch role.") public boolean isAssignmentValid() {
    return status != MembershipStatus.ACTIVE || role != null;
  }
}
