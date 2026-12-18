package com.sisa.domain.organization.service;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MembershipAccessService implements MembershipAccess {

  private static final Set<BranchAction> HQ_ADMIN_ACTIONS =
      Set.of(
          BranchAction.VIEW_BRANCH,
          BranchAction.UPDATE_BRANCH,
          BranchAction.VIEW_STAFF,
          BranchAction.MANAGE_MEMBERSHIP,
          BranchAction.INVITE_STAFF,
          BranchAction.VIEW_TASK,
          BranchAction.DISTRIBUTE_TASK,
          BranchAction.REVIEW_TASK);

  private static final Set<BranchAction> MANAGER_ACTIONS =
      Set.of(
          BranchAction.VIEW_BRANCH,
          BranchAction.VIEW_STAFF,
          BranchAction.MANAGE_MEMBERSHIP,
          BranchAction.INVITE_STAFF,
          BranchAction.VIEW_TASK,
          BranchAction.ASSIGN_TASK,
          BranchAction.EXECUTE_TASK,
          BranchAction.REVIEW_TASK,
          BranchAction.READ_BOARD,
          BranchAction.WRITE_BOARD);

  private static final Set<BranchAction> STAFF_ACTIONS =
      Set.of(
          BranchAction.VIEW_BRANCH,
          BranchAction.VIEW_TASK,
          BranchAction.EXECUTE_TASK,
          BranchAction.READ_BOARD,
          BranchAction.WRITE_BOARD);

  private final UserRepository userRepository;
  private final TenantRepository tenantRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final BranchRepository branchRepository;
  private final BranchMembershipRepository branchMembershipRepository;

  @Override
  public void requireTenant(Long userId, Long tenantId) {
    requireActiveTenantMembership(userId, tenantId);
  }

  @Override
  public void requireBranch(Long userId, Long tenantId, Long branchId, BranchAction action) {
    TenantMembership tenantMembership = requireActiveTenantMembership(userId, tenantId);

    requireActiveBranch(tenantId, branchId);

    if (action == null) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }

    if (tenantMembership.getRole() == TenantRole.HQ_ADMIN) {
      requireHqAdminAction(tenantId, branchId, tenantMembership.getId(), action);
      return;
    }

    if (tenantMembership.getRole() != TenantRole.MEMBER) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }

    BranchMembership branchMembership =
        requireActiveBranchMembership(tenantId, branchId, tenantMembership.getId());

    requireMemberAction(branchMembership.getRole(), action);
  }

  @Override
  public boolean canAccessBranch(Long userId, Long tenantId, Long branchId, BranchAction action) {
    try {
      requireBranch(userId, tenantId, branchId, action);
      return true;
    } catch (BusinessException exception) {
      if (exception.getErrorCode() == OrganizationErrorCode.FORBIDDEN
          || exception.getErrorCode() == OrganizationErrorCode.MEMBERSHIP_REQUIRED
          || exception.getErrorCode() == OrganizationErrorCode.NOT_FOUND) {
        return false;
      }
      throw exception;
    }
  }

  private TenantMembership requireActiveTenantMembership(Long userId, Long tenantId) {
    if (userId == null) {
      throw new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    }

    userRepository
        .findById(userId)
        .filter(User::isActive)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED));

    if (tenantId == null) {
      throw new BusinessException(OrganizationErrorCode.NOT_FOUND);
    }

    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenantId, userId)
            .filter(found -> found.getStatus() == MembershipStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED));

    tenantRepository
        .findByIdAndStatus(tenantId, OrganizationStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.NOT_FOUND));

    return membership;
  }

  private void requireActiveBranch(Long tenantId, Long branchId) {
    if (branchId == null) {
      throw new BusinessException(OrganizationErrorCode.NOT_FOUND);
    }

    branchRepository
        .findByTenantIdAndId(tenantId, branchId)
        .filter(branch -> branch.getStatus() == OrganizationStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.NOT_FOUND));
  }

  private BranchMembership requireActiveBranchMembership(
      Long tenantId, Long branchId, Long tenantMembershipId) {
    return branchMembershipRepository
        .findByTenantIdAndBranchIdAndTenantMembershipId(tenantId, branchId, tenantMembershipId)
        .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  private void requireHqAdminAction(
      Long tenantId, Long branchId, Long tenantMembershipId, BranchAction action) {
    if (HQ_ADMIN_ACTIONS.contains(action)) {
      return;
    }

    if (action == BranchAction.ASSIGN_TASK
        || action == BranchAction.READ_BOARD
        || action == BranchAction.WRITE_BOARD) {
      requireActiveBranchMembership(tenantId, branchId, tenantMembershipId);
      return;
    }

    throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
  }

  private void requireMemberAction(BranchRole role, BranchAction action) {
    if (role == BranchRole.MANAGER && MANAGER_ACTIONS.contains(action)) {
      return;
    }

    if (role == BranchRole.STAFF && STAFF_ACTIONS.contains(action)) {
      return;
    }

    throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
  }
}
