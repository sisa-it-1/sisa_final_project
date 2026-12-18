package com.sisa.domain.organization.service;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.dto.response.BranchResponse;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.event.BranchCreatedEvent;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BranchService {

  private static final String BRANCH_NAME_CONSTRAINT = "uk_branches_tenant_name";

  private final BranchRepository branchRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final BranchMembershipRepository branchMembershipRepository;
  private final MembershipAccess membershipAccess;
  private final ApplicationEventPublisher eventPublisher;

  @Transactional
  public BranchResponse create(Long userId, Long tenantId, String name, String address) {
    requireHqAdmin(userId, tenantId);

    Branch branch = Branch.create(tenantId, name, address);

    if (branchRepository.existsByTenantIdAndName(tenantId, branch.getName())) {
      throw new BusinessException(OrganizationErrorCode.BRANCH_CONFLICT);
    }

    Branch saved;
    try {
      saved = branchRepository.saveAndFlush(branch);
    } catch (DataIntegrityViolationException exception) {
      if (isBranchNameConflict(exception)) {
        throw new BusinessException(OrganizationErrorCode.BRANCH_CONFLICT);
      }
      throw exception;
    }

    eventPublisher.publishEvent(new BranchCreatedEvent(tenantId, saved.getId()));
    return toResponse(saved);
  }

  @Transactional(readOnly = true)
  public Page<BranchResponse> list(Long userId, Long tenantId, int page, int size) {
    return list(userId, tenantId, OrganizationStatus.ACTIVE, page, size);
  }

  @Transactional(readOnly = true)
  public Page<BranchResponse> list(
      Long userId, Long tenantId, OrganizationStatus status, int page, int size) {
    TenantMembership membership = requireActiveTenantMembership(userId, tenantId);
    if (status != OrganizationStatus.ACTIVE) {
      return Page.empty(PageRequest.of(page, size));
    }

    if (membership.getRole() == TenantRole.HQ_ADMIN) {
      PageRequest pageable = PageRequest.of(page, size, Sort.by("id").ascending());
      return branchRepository
          .findByTenantIdAndStatus(tenantId, OrganizationStatus.ACTIVE, pageable)
          .map(this::toResponse);
    }

    PageRequest pageable = PageRequest.of(page, size);
    return branchMembershipRepository
        .findActiveBranchesPage(tenantId, membership.getId(), pageable)
        .map(this::toResponse);
  }

  @Transactional(readOnly = true)
  public BranchResponse get(Long userId, Long tenantId, Long branchId) {
    membershipAccess.requireBranch(userId, tenantId, branchId, BranchAction.VIEW_BRANCH);

    Branch branch =
        branchRepository
            .findByTenantIdAndId(tenantId, branchId)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.NOT_FOUND));

    return toResponse(branch);
  }

  @Transactional
  public BranchResponse update(
      Long userId,
      Long tenantId,
      Long branchId,
      String name,
      boolean addressProvided,
      String address) {
    membershipAccess.requireBranch(userId, tenantId, branchId, BranchAction.UPDATE_BRANCH);

    Branch branch =
        branchRepository
            .findByTenantIdAndId(tenantId, branchId)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.NOT_FOUND));

    String updatedAddress = addressProvided ? address : branch.getAddress();
    branch.update(name, updatedAddress);

    try {
      branchRepository.flush();
    } catch (DataIntegrityViolationException exception) {
      if (isBranchNameConflict(exception)) {
        throw new BusinessException(OrganizationErrorCode.BRANCH_CONFLICT);
      }
      throw exception;
    }

    return toResponse(branch);
  }

  private void requireHqAdmin(Long userId, Long tenantId) {
    TenantMembership membership = requireActiveTenantMembership(userId, tenantId);
    if (membership.getRole() != TenantRole.HQ_ADMIN) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }
  }

  private TenantMembership requireActiveTenantMembership(Long userId, Long tenantId) {
    membershipAccess.requireTenant(userId, tenantId);

    return tenantMembershipRepository
        .findByTenantIdAndUserId(tenantId, userId)
        .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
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
