package com.sisa.domain.organization.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.user.entity.User;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record InvitationCreateRequest(
    @NotBlank @Email @Size(max = 254) @Pattern(regexp = "[\\x00-\\x7F]*") String email,
    @NotNull TenantRole tenantRole,
    @Positive Long branchId,
    BranchRole branchRole) {

  public InvitationCreateRequest {
    if (email != null) {
      email = User.normalizeEmail(email);
    }
  }

  @JsonIgnore
  @AssertTrue(
      message = "Branch ID and role are required for MEMBER and must be absent for HQ_ADMIN.")
  public boolean isBranchAssignmentValid() {
    return tenantRole == null
        || (tenantRole == TenantRole.HQ_ADMIN
            ? branchId == null && branchRole == null
            : branchId != null && branchRole != null);
  }
}
