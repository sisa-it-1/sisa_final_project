package com.sisa.domain.organization.service;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.dto.response.MembershipResponse;
import com.sisa.domain.organization.dto.response.MyTenantsResponse;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MembershipQueryService {

  private final MembershipAccess membershipAccess;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final UserRepository userRepository;
  private final BranchMembershipRepository branchMembershipRepository;

  @Transactional(readOnly = true)
  public MyTenantsResponse findMyTenants(Long userId) {
    return new MyTenantsResponse(
        tenantMembershipRepository.findActiveTenantSummariesByUserId(userId));
  }

  @Transactional(readOnly = true)
  public Page<TenantMembership> list(
      Long userId, Long tenantId, Long branchId, MembershipStatus status, int page, int size) {
    if (branchId != null) {
      membershipAccess.requireBranch(userId, tenantId, branchId, BranchAction.VIEW_STAFF);

      return tenantMembershipRepository.findByTenantIdAndStatusAndActiveBranchAssignment(
          tenantId, status, branchId, PageRequest.of(page, size));
    }

    membershipAccess.requireTenant(userId, tenantId);

    TenantMembership requester =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenantId, userId)
            .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED));

    if (requester.getRole() != TenantRole.HQ_ADMIN) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }

    return tenantMembershipRepository.findByTenantIdAndStatus(
        tenantId, status, PageRequest.of(page, size, Sort.by("id").ascending()));
  }

  @Transactional(readOnly = true)
  public Page<MembershipResponse> listResponses(
      Long userId, Long tenantId, Long branchId, MembershipStatus status, int page, int size) {
    Page<TenantMembership> memberships = list(userId, tenantId, branchId, status, page, size);

    if (memberships.isEmpty()) {
      return memberships.map(this::toResponseWithoutDetails);
    }

    List<Long> userIds =
        memberships.getContent().stream().map(TenantMembership::getUserId).toList();
    List<Long> membershipIds =
        memberships.getContent().stream().map(TenantMembership::getId).toList();

    Map<Long, String> displayNames =
        userRepository.findAllById(userIds).stream()
            .collect(Collectors.toMap(User::getId, User::getDisplayName));

    Map<Long, List<BranchMembership>> assignmentsByMembership =
        branchMembershipRepository
            .findVisibleAssignments(tenantId, membershipIds, branchId)
            .stream()
            .collect(Collectors.groupingBy(BranchMembership::getTenantMembershipId));

    return memberships.map(
        membership ->
            toResponse(
                membership,
                displayNames.get(membership.getUserId()),
                assignmentsByMembership.getOrDefault(membership.getId(), List.of())));
  }

  private MembershipResponse toResponseWithoutDetails(TenantMembership membership) {
    return toResponse(membership, null, List.of());
  }

  private MembershipResponse toResponse(
      TenantMembership membership, String displayName, List<BranchMembership> assignments) {
    List<MembershipResponse.BranchItem> branches =
        assignments.stream()
            .map(
                assignment ->
                    new MembershipResponse.BranchItem(
                        assignment.getBranchId().toString(),
                        assignment.getRole(),
                        assignment.getStatus()))
            .toList();

    return new MembershipResponse(
        membership.getId().toString(),
        membership.getUserId().toString(),
        displayName,
        membership.getRole(),
        membership.getStatus(),
        branches);
  }
}
