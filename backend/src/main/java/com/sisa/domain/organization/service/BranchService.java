package com.sisa.domain.organization.service;

import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.dto.response.BranchResponse;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BranchService {

  private static final String BRANCH_NAME_CONSTRAINT = "uk_branches_tenant_name";

  private final BranchRepository branchRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final MembershipAccess membershipAccess;

  @Transactional
  public BranchResponse create(Long userId, Long tenantId, String name, String address) {
    requireHqAdmin(userId, tenantId);

    Branch branch = Branch.create(tenantId, name, address);

    if (branchRepository.existsByTenantIdAndName(tenantId, branch.getName())) {
      throw new BusinessException(OrganizationErrorCode.BRANCH_CONFLICT);
    }

    try {
      Branch saved = branchRepository.saveAndFlush(branch);
      return toResponse(saved);
    } catch (DataIntegrityViolationException exception) {
      if (isBranchNameConflict(exception)) {
        throw new BusinessException(OrganizationErrorCode.BRANCH_CONFLICT);
      }
      throw exception;
    }
  }

  private void requireHqAdmin(Long userId, Long tenantId) {
    membershipAccess.requireTenant(userId, tenantId);

    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenantId, userId)
            .filter(found -> found.getStatus() == MembershipStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED));

    if (membership.getRole() != TenantRole.HQ_ADMIN) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }
  }

  private boolean isBranchNameConflict(DataIntegrityViolationException exception) {
    Throwable cause = exception;

    while (cause != null) {
      if (cause instanceof ConstraintViolationException violation) {
        String constraintName = violation.getConstraintName();

        return BRANCH_NAME_CONSTRAINT.equals(constraintName)
            || ("branches." + BRANCH_NAME_CONSTRAINT).equals(constraintName);
      }

      cause = cause.getCause();
    }

    return false;
  }

  private BranchResponse toResponse(Branch branch) {
    return new BranchResponse(
        branch.getId().toString(), branch.getName(), branch.getAddress(), branch.getStatus());
  }
}
