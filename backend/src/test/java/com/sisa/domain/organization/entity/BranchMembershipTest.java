package com.sisa.domain.organization.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BranchMembershipTest {
  private static final LocalDateTime ASSIGNED_AT = LocalDateTime.of(2026, 12, 13, 9, 0);
  private static final LocalDateTime UNASSIGNED_AT = ASSIGNED_AT.plusDays(1);

  @Test
  void rejectsMissingInitialAssignmentTime() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> BranchMembership.assign(1L, 2L, 3L, BranchRole.STAFF, null))
        .withMessage("Assigned At cannot be null");
  }

  @Test
  void initializesActiveAssignment() {
    BranchMembership membership = createMembership();

    assertThat(membership.getTenantId()).isEqualTo(1L);
    assertThat(membership.getBranchId()).isEqualTo(2L);
    assertThat(membership.getTenantMembershipId()).isEqualTo(3L);
    assertThat(membership.getRole()).isEqualTo(BranchRole.STAFF);
    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(membership.getAssignedAt()).isEqualTo(ASSIGNED_AT);
    assertThat(membership.getUnassignedAt()).isNull();
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void rejectsMissingOrEarlierUnassignmentTime(boolean missing) {
    BranchMembership membership = createMembership();
    LocalDateTime time = missing ? null : ASSIGNED_AT.minusSeconds(1);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> membership.unassign(time))
        .withMessage(
            missing
                ? "Unassigned time cannot be null"
                : "Unassigned time cannot be before assigned time");

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(membership.getUnassignedAt()).isNull();
  }

  @ParameterizedTest
  @ValueSource(longs = {0, 1})
  void unassignsAtOrAfterAssignment(long seconds) {
    BranchMembership membership = createMembership();
    LocalDateTime time = ASSIGNED_AT.plusSeconds(seconds);

    membership.unassign(time);

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    assertThat(membership.getAssignedAt()).isEqualTo(ASSIGNED_AT);
    assertThat(membership.getUnassignedAt()).isEqualTo(time);
  }

  @Test
  void keepsOriginalUnassignmentWhenAlreadyInactive() {
    BranchMembership membership = createInactiveMembership();

    membership.unassign(UNASSIGNED_AT.plusDays(1));

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    assertThat(membership.getUnassignedAt()).isEqualTo(UNASSIGNED_AT);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void rejectsMissingOrEarlierReassignmentTime(boolean missing) {
    BranchMembership membership = createInactiveMembership();
    LocalDateTime time = missing ? null : UNASSIGNED_AT.minusSeconds(1);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> membership.reactivate(time))
        .withMessage(
            missing
                ? "Reassignment time cannot be null"
                : "Reassignment time cannot be before unassigned time");

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    assertThat(membership.getAssignedAt()).isEqualTo(ASSIGNED_AT);
    assertThat(membership.getUnassignedAt()).isEqualTo(UNASSIGNED_AT);
  }

  @ParameterizedTest
  @ValueSource(longs = {0, 1})
  void reassignsAtOrAfterUnassignment(long seconds) {
    BranchMembership membership = createInactiveMembership();
    LocalDateTime time = UNASSIGNED_AT.plusSeconds(seconds);

    membership.reactivate(time);

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(membership.getAssignedAt()).isEqualTo(time);
    assertThat(membership.getUnassignedAt()).isNull();
  }

  @Test
  void keepsOriginalAssignmentWhenAlreadyActive() {
    BranchMembership membership = createMembership();

    membership.reactivate(UNASSIGNED_AT);

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(membership.getAssignedAt()).isEqualTo(ASSIGNED_AT);
    assertThat(membership.getUnassignedAt()).isNull();
  }

  @Test
  void changesOnlyTheRole() {
    BranchMembership membership = createMembership();

    membership.changeRole(BranchRole.MANAGER);

    assertThat(membership.getRole()).isEqualTo(BranchRole.MANAGER);
    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(membership.getAssignedAt()).isEqualTo(ASSIGNED_AT);
    assertThat(membership.getUnassignedAt()).isNull();
  }

  @Test
  void rejectsMissingRole() {
    BranchMembership membership = createMembership();

    assertThatIllegalArgumentException()
        .isThrownBy(() -> membership.changeRole(null))
        .withMessage("New role cannot be null");

    assertThat(membership.getRole()).isEqualTo(BranchRole.STAFF);
  }

  private BranchMembership createMembership() {
    return BranchMembership.assign(1L, 2L, 3L, BranchRole.STAFF, ASSIGNED_AT);
  }

  private BranchMembership createInactiveMembership() {
    BranchMembership membership = createMembership();
    membership.unassign(UNASSIGNED_AT);
    return membership;
  }
}
