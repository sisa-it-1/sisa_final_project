package com.sisa.domain.task.service;

import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AssignmentActorResolver {

  private final TenantMembershipRepository tenantMembershipRepository;
  private final BranchMembershipRepository branchMembershipRepository;
  private final MembershipAccess membershipAccess;

  public AssignmentActor resolve(AuthenticatedUser principal, Long pathTenantId) {
    if (principal == null) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }
    Long tenantId = principal.requireTenantId();
    if (!tenantId.equals(pathTenantId)) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    membershipAccess.requireTenant(principal.userId(), tenantId);
    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenantId, principal.userId())
            .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));

    if (membership.getRole() == TenantRole.HQ_ADMIN) {
      return new AssignmentActor(
          principal.userId(),
          tenantId,
          membership.getId(),
          TaskRole.HQ_ADMIN,
          Set.of(),
          Set.of(),
          Set.of());
    }

    Set<Long> activeBranchIds =
        branchMembershipRepository.findActiveBranches(tenantId, membership.getId()).stream()
            .map(Branch::getId)
            .collect(Collectors.toSet());
    List<BranchMembership> branchMemberships =
        branchMembershipRepository
            .findByTenantIdAndTenantMembershipIdAndStatus(
                tenantId, membership.getId(), MembershipStatus.ACTIVE)
            .stream()
            .filter(branch -> activeBranchIds.contains(branch.getBranchId()))
            .toList();

    Set<Long> managedBranchIds =
        branchMemberships.stream()
            .filter(branch -> branch.getRole() == BranchRole.MANAGER)
            .map(BranchMembership::getBranchId)
            .collect(Collectors.toSet());

    Set<Long> staffBranchIds =
        branchMemberships.stream()
            .filter(branch -> branch.getRole() == BranchRole.STAFF)
            .map(BranchMembership::getBranchId)
            .collect(Collectors.toSet());

    TaskRole role = managedBranchIds.isEmpty() ? TaskRole.STAFF : TaskRole.BRANCH_MANAGER;

    return new AssignmentActor(
        principal.userId(),
        tenantId,
        membership.getId(),
        role,
        managedBranchIds,
        staffBranchIds,
        activeBranchIds);
  }
}
