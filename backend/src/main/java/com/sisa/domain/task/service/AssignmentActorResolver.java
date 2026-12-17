package com.sisa.domain.task.service;

import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchMembershipStatus;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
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
  private final TenantRepository tenantRepository;

  public AssignmentActor resolve(AuthenticatedUser principal, Long tenantId) {
    if (principal == null || tenantId == null || tenantId <= 0) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    if (tenantRepository.findByIdAndStatus(tenantId, OrganizationStatus.ACTIVE).isEmpty()) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    List<TenantMembership> memberships =
        tenantMembershipRepository.findAllByUser_IdAndTenantIdAndStatus(
            principal.userId(), tenantId, OrganizationStatus.ACTIVE);

    if (memberships.size() != 1) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    TenantMembership membership = memberships.get(0);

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

    List<BranchMembership> branchMemberships =
        branchMembershipRepository.findAllByTenantMembershipIdAndTenantIdAndStatus(
            membership.getId(), tenantId, BranchMembershipStatus.ACTIVE);

    Set<Long> activeBranchIds =
        branchMemberships.stream().map(BranchMembership::getBranchId).collect(Collectors.toSet());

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
