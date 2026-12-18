package com.sisa.domain.organization.service;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MembershipService {
  private final MembershipAccess membershipAccess;
  private final TenantRepository tenantRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final BranchMembershipRepository branchMembershipRepository;

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void updateTenantMembership(
      Long userId, Long tenantId, Long membershipId, TenantRole role, MembershipStatus status) {
    lockTenant(tenantId);
    if (!isHqAdmin(userId, tenantId)) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }
    TenantMembership target = findMembership(tenantId, membershipId);
    TenantRole nextRole = role == null ? target.getRole() : role;
    MembershipStatus nextStatus = status == null ? target.getStatus() : status;
    if (target.getRole() == TenantRole.HQ_ADMIN
        && target.getStatus() == MembershipStatus.ACTIVE
        && (nextRole != TenantRole.HQ_ADMIN || nextStatus != MembershipStatus.ACTIVE)
        && tenantMembershipRepository.countByTenantIdAndStatusAndRole(
                tenantId, MembershipStatus.ACTIVE, TenantRole.HQ_ADMIN)
            <= 1) {
      throw new BusinessException(OrganizationErrorCode.MEMBERSHIP_CONFLICT);
    }

    target.changeRole(nextRole);
    if (nextStatus == MembershipStatus.ACTIVE) {
      target.reactivate();
    } else if (target.getStatus() == MembershipStatus.ACTIVE) {
      LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
      target.deactivate(now);
      branchMembershipRepository
          .findByTenantIdAndTenantMembershipIdAndStatus(
              tenantId, membershipId, MembershipStatus.ACTIVE)
          .forEach(assignment -> assignment.unassign(now));
    }
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void putBranchMembership(
      Long userId,
      Long tenantId,
      Long membershipId,
      Long branchId,
      BranchRole role,
      MembershipStatus status) {
    if (status == null || (status == MembershipStatus.ACTIVE && role == null)) {
      throw new IllegalArgumentException(
          "An assignment status and a role for active assignments are required");
    }
    lockTenant(tenantId);
    membershipAccess.requireBranch(userId, tenantId, branchId, BranchAction.MANAGE_MEMBERSHIP);
    TenantMembership target = findMembership(tenantId, membershipId);
    if (target.getStatus() != MembershipStatus.ACTIVE) {
      throw new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    }
    var assignment =
        branchMembershipRepository.findByTenantIdAndBranchIdAndTenantMembershipId(
            tenantId, branchId, membershipId);
    if (!isHqAdmin(userId, tenantId)
        && (target.getRole() == TenantRole.HQ_ADMIN
            || role == BranchRole.MANAGER
            || assignment
                .filter(existing -> existing.getRole() == BranchRole.MANAGER)
                .isPresent())) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }

    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    if (status == MembershipStatus.INACTIVE) {
      assignment.ifPresent(existing -> existing.unassign(now));
    } else if (assignment.isPresent()) {
      BranchMembership existing = assignment.get();
      existing.changeRole(role);
      existing.reactivate(now);
    } else {
      branchMembershipRepository.save(
          BranchMembership.assign(tenantId, branchId, membershipId, role, now));
    }
  }

  private void lockTenant(Long tenantId) {
    if (tenantId == null || tenantRepository.findForUpdate(tenantId).isEmpty()) {
      throw new BusinessException(OrganizationErrorCode.NOT_FOUND);
    }
  }

  private boolean isHqAdmin(Long userId, Long tenantId) {
    membershipAccess.requireTenant(userId, tenantId);
    return tenantMembershipRepository
        .findByTenantIdAndUserId(tenantId, userId)
        .filter(membership -> membership.getRole() == TenantRole.HQ_ADMIN)
        .isPresent();
  }

  private TenantMembership findMembership(Long tenantId, Long membershipId) {
    return tenantMembershipRepository
        .findByTenantIdAndId(tenantId, membershipId)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.NOT_FOUND));
  }
}
