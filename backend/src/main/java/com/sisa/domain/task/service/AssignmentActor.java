package com.sisa.domain.task.service;

import java.util.Set;

public record AssignmentActor(
    Long userId,
    Long tenantId,
    Long tenantMembershipId,
    TaskRole role,
    Set<Long> managedBranchIds,
    Set<Long> staffBranchIds,
    Set<Long> activeBranchIds) {

  public AssignmentActor {
    if (userId == null || tenantId == null || tenantMembershipId == null || role == null) {
      throw new IllegalArgumentException("Assignment actor information is required.");
    }

    managedBranchIds = managedBranchIds == null ? Set.of() : Set.copyOf(managedBranchIds);
    staffBranchIds = staffBranchIds == null ? Set.of() : Set.copyOf(staffBranchIds);
    activeBranchIds = activeBranchIds == null ? Set.of() : Set.copyOf(activeBranchIds);
  }

  /** 기존 6개 인자 생성자 호환용. STAFF 역할은 기존 activeBranchIds를 STAFF 지점으로 취급한다. */
  public AssignmentActor(
      Long userId,
      Long tenantId,
      Long tenantMembershipId,
      TaskRole role,
      Set<Long> managedBranchIds,
      Set<Long> activeBranchIds) {
    this(
        userId,
        tenantId,
        tenantMembershipId,
        role,
        managedBranchIds,
        role == TaskRole.STAFF ? activeBranchIds : Set.of(),
        activeBranchIds);
  }

  /** 기존 5개 인자 생성자 호환용. */
  public AssignmentActor(
      Long userId,
      Long tenantId,
      Long tenantMembershipId,
      TaskRole role,
      Set<Long> managedBranchIds) {
    this(
        userId,
        tenantId,
        tenantMembershipId,
        role,
        managedBranchIds,
        role == TaskRole.STAFF ? managedBranchIds : Set.of(),
        managedBranchIds);
  }

  public boolean isHqAdmin() {
    return role == TaskRole.HQ_ADMIN;
  }

  public boolean isBranchManager() {
    return !managedBranchIds.isEmpty();
  }

  public boolean isStaff() {
    return !staffBranchIds.isEmpty();
  }

  public boolean isStaff(Long branchId) {
    return branchId != null && staffBranchIds.contains(branchId);
  }

  public boolean managesBranch(Long branchId) {
    return isHqAdmin() || managedBranchIds.contains(branchId);
  }
}
