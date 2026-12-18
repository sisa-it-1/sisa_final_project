package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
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
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MembershipAccessServiceTest {

  private static final Long USER_ID = 1L;
  private static final Long TENANT_ID = 10L;
  private static final Long BRANCH_ID = 100L;
  private static final Long TENANT_MEMBERSHIP_ID = 1000L;
  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 15, 9, 0);

  @Mock private UserRepository userRepository;
  @Mock private TenantRepository tenantRepository;
  @Mock private TenantMembershipRepository tenantMembershipRepository;
  @Mock private BranchRepository branchRepository;
  @Mock private BranchMembershipRepository branchMembershipRepository;

  @InjectMocks private MembershipAccessService membershipAccessService;

  @Test
  void allowsActiveHqAdminMembership() {
    mockActiveUser();
    mockActiveTenant();
    mockActiveTenantMembership(TenantRole.HQ_ADMIN);

    assertThatCode(() -> membershipAccessService.requireTenant(USER_ID, TENANT_ID))
        .doesNotThrowAnyException();
  }

  @Test
  void allowsActiveMemberMembership() {
    mockActiveUser();
    mockActiveTenant();
    mockActiveTenantMembership(TenantRole.MEMBER);

    assertThatCode(() -> membershipAccessService.requireTenant(USER_ID, TENANT_ID))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsNonexistentUser() {
    when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());

    assertTenantAccessRejected(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  @Test
  void rejectsPendingUser() {
    User user = mock(User.class);
    when(user.isActive()).thenReturn(false);
    when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

    assertTenantAccessRejected(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  @Test
  void rejectsSuspendedUser() {
    User user = mock(User.class);
    when(user.isActive()).thenReturn(false);
    when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));

    assertTenantAccessRejected(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  @Test
  void rejectsMissingOrInactiveTenant() {
    mockActiveUser();
    mockActiveTenantMembership(TenantRole.MEMBER);

    when(tenantRepository.findByIdAndStatus(TENANT_ID, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.empty());

    assertTenantAccessRejected(OrganizationErrorCode.NOT_FOUND);
  }

  @Test
  void rejectsMissingTenantMembership() {
    mockActiveUser();

    when(tenantMembershipRepository.findByTenantIdAndUserId(TENANT_ID, USER_ID))
        .thenReturn(Optional.empty());

    assertTenantAccessRejected(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    verifyNoInteractions(tenantRepository);
  }

  @Test
  void rejectsInactiveTenantMembership() {
    mockActiveUser();

    TenantMembership membership =
        TenantMembership.join(TENANT_ID, USER_ID, TenantRole.MEMBER, JOINED_AT);
    membership.deactivate(JOINED_AT.plusDays(1));

    when(tenantMembershipRepository.findByTenantIdAndUserId(TENANT_ID, USER_ID))
        .thenReturn(Optional.of(membership));

    assertTenantAccessRejected(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    verifyNoInteractions(tenantRepository);
  }

  @Test
  void rejectsNullUserId() {
    assertThatThrownBy(() -> membershipAccessService.requireTenant(null, TENANT_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  @Test
  void rejectsNullTenantId() {
    mockActiveUser();

    assertThatThrownBy(() -> membershipAccessService.requireTenant(USER_ID, null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));
  }

  @ParameterizedTest
  @CsvSource({
    "VIEW_BRANCH, ALLOWED",
    "UPDATE_BRANCH, ALLOWED",
    "VIEW_STAFF, ALLOWED",
    "MANAGE_MEMBERSHIP, ALLOWED",
    "INVITE_STAFF, ALLOWED",
    "VIEW_TASK, ALLOWED",
    "DISTRIBUTE_TASK, ALLOWED",
    "ASSIGN_TASK, MEMBERSHIP_REQUIRED",
    "EXECUTE_TASK, FORBIDDEN",
    "REVIEW_TASK, ALLOWED",
    "READ_BOARD, MEMBERSHIP_REQUIRED",
    "WRITE_BOARD, MEMBERSHIP_REQUIRED"
  })
  void validatesHqAdminActionsWithoutBranchMembership(BranchAction action, String expected) {
    mockBranchAccess(TenantRole.HQ_ADMIN);

    if ("MEMBERSHIP_REQUIRED".equals(expected)) {
      mockMissingBranchMembership();
    }

    assertBranchAccess(action, expected);

    if (!"MEMBERSHIP_REQUIRED".equals(expected)) {
      verifyNoInteractions(branchMembershipRepository);
    }
  }

  @ParameterizedTest
  @CsvSource({
    "VIEW_BRANCH, ALLOWED",
    "UPDATE_BRANCH, ALLOWED",
    "VIEW_STAFF, ALLOWED",
    "MANAGE_MEMBERSHIP, ALLOWED",
    "INVITE_STAFF, ALLOWED",
    "VIEW_TASK, ALLOWED",
    "DISTRIBUTE_TASK, ALLOWED",
    "ASSIGN_TASK, ALLOWED",
    "EXECUTE_TASK, FORBIDDEN",
    "REVIEW_TASK, ALLOWED",
    "READ_BOARD, ALLOWED",
    "WRITE_BOARD, ALLOWED"
  })
  void validatesHqAdminActionsWithBranchMembership(BranchAction action, String expected) {
    mockBranchAccess(TenantRole.HQ_ADMIN);

    if (action == BranchAction.ASSIGN_TASK
        || action == BranchAction.READ_BOARD
        || action == BranchAction.WRITE_BOARD) {
      mockActiveBranchMembership(BranchRole.STAFF);
    }

    assertBranchAccess(action, expected);

    if (action != BranchAction.ASSIGN_TASK
        && action != BranchAction.READ_BOARD
        && action != BranchAction.WRITE_BOARD) {
      verifyNoInteractions(branchMembershipRepository);
    }
  }

  @ParameterizedTest
  @CsvSource({
    "VIEW_BRANCH, ALLOWED",
    "UPDATE_BRANCH, FORBIDDEN",
    "VIEW_STAFF, ALLOWED",
    "MANAGE_MEMBERSHIP, ALLOWED",
    "INVITE_STAFF, ALLOWED",
    "VIEW_TASK, ALLOWED",
    "DISTRIBUTE_TASK, FORBIDDEN",
    "ASSIGN_TASK, ALLOWED",
    "EXECUTE_TASK, ALLOWED",
    "REVIEW_TASK, ALLOWED",
    "READ_BOARD, ALLOWED",
    "WRITE_BOARD, ALLOWED"
  })
  void validatesManagerActions(BranchAction action, String expected) {
    mockBranchAccess(TenantRole.MEMBER);
    mockActiveBranchMembership(BranchRole.MANAGER);

    assertBranchAccess(action, expected);
  }

  @ParameterizedTest
  @CsvSource({
    "VIEW_BRANCH, ALLOWED",
    "UPDATE_BRANCH, FORBIDDEN",
    "VIEW_STAFF, FORBIDDEN",
    "MANAGE_MEMBERSHIP, FORBIDDEN",
    "INVITE_STAFF, FORBIDDEN",
    "VIEW_TASK, ALLOWED",
    "DISTRIBUTE_TASK, FORBIDDEN",
    "ASSIGN_TASK, FORBIDDEN",
    "EXECUTE_TASK, ALLOWED",
    "REVIEW_TASK, FORBIDDEN",
    "READ_BOARD, ALLOWED",
    "WRITE_BOARD, ALLOWED"
  })
  void validatesStaffActions(BranchAction action, String expected) {
    mockBranchAccess(TenantRole.MEMBER);
    mockActiveBranchMembership(BranchRole.STAFF);

    assertBranchAccess(action, expected);
  }

  @Test
  void rejectsMissingOrForeignTenantBranch() {
    mockActiveUser();
    mockActiveTenant();
    mockActiveTenantMembership(TenantRole.HQ_ADMIN);

    when(branchRepository.findByTenantIdAndId(TENANT_ID, BRANCH_ID)).thenReturn(Optional.empty());

    assertBranchAccess(BranchAction.VIEW_BRANCH, "NOT_FOUND");
    verifyNoInteractions(branchMembershipRepository);
  }

  @Test
  void rejectsInactiveBranch() {
    mockActiveUser();
    mockActiveTenant();
    mockActiveTenantMembership(TenantRole.HQ_ADMIN);

    Branch branch = mock(Branch.class);
    when(branch.getStatus()).thenReturn(OrganizationStatus.INACTIVE);
    when(branchRepository.findByTenantIdAndId(TENANT_ID, BRANCH_ID))
        .thenReturn(Optional.of(branch));

    assertBranchAccess(BranchAction.VIEW_BRANCH, "NOT_FOUND");
    verifyNoInteractions(branchMembershipRepository);
  }

  @Test
  void rejectsMissingBranchMembership() {
    mockBranchAccess(TenantRole.MEMBER);
    mockMissingBranchMembership();

    assertBranchAccess(BranchAction.VIEW_BRANCH, "MEMBERSHIP_REQUIRED");
  }

  @Test
  void rejectsInactiveBranchMembership() {
    mockBranchAccess(TenantRole.MEMBER);
    mockInactiveBranchMembership();

    assertBranchAccess(BranchAction.VIEW_BRANCH, "MEMBERSHIP_REQUIRED");
  }

  @ParameterizedTest
  @CsvSource({"READ_BOARD", "WRITE_BOARD"})
  void rejectsHqAdminBoardAccessWithInactiveBranchMembership(BranchAction action) {
    mockBranchAccess(TenantRole.HQ_ADMIN);
    mockInactiveBranchMembership();

    assertBranchAccess(action, "MEMBERSHIP_REQUIRED");
  }

  @Test
  void rejectsBranchAccessWithInactiveTenantMembership() {
    mockActiveUser();

    TenantMembership membership =
        TenantMembership.join(TENANT_ID, USER_ID, TenantRole.HQ_ADMIN, JOINED_AT);
    membership.deactivate(JOINED_AT.plusDays(1));

    when(tenantMembershipRepository.findByTenantIdAndUserId(TENANT_ID, USER_ID))
        .thenReturn(Optional.of(membership));

    assertBranchAccess(BranchAction.VIEW_BRANCH, "MEMBERSHIP_REQUIRED");

    verifyNoInteractions(tenantRepository, branchRepository, branchMembershipRepository);
  }

  @Test
  void rejectsNullBranchId() {
    mockActiveUser();
    mockActiveTenant();
    mockActiveTenantMembership(TenantRole.HQ_ADMIN);

    assertThatThrownBy(
            () ->
                membershipAccessService.requireBranch(
                    USER_ID, TENANT_ID, null, BranchAction.VIEW_BRANCH))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));

    verifyNoInteractions(branchRepository, branchMembershipRepository);
  }

  @Test
  void rejectsNullBranchAction() {
    mockActiveUser();
    mockActiveTenant();
    mockActiveTenantMembership(TenantRole.HQ_ADMIN);

    when(branchRepository.findByTenantIdAndId(TENANT_ID, BRANCH_ID))
        .thenReturn(Optional.of(Branch.create(TENANT_ID, "店舗A", null)));

    assertBranchAccess(null, "FORBIDDEN");
    verifyNoInteractions(branchMembershipRepository);
  }

  private void mockActiveUser() {
    User user = mock(User.class);
    when(user.isActive()).thenReturn(true);
    when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
  }

  private void mockActiveTenant() {
    Tenant tenant = Tenant.create("会社A");

    when(tenantRepository.findByIdAndStatus(TENANT_ID, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(tenant));
  }

  private void mockActiveTenantMembership(TenantRole role) {
    TenantMembership membership = TenantMembership.join(TENANT_ID, USER_ID, role, JOINED_AT);

    when(tenantMembershipRepository.findByTenantIdAndUserId(TENANT_ID, USER_ID))
        .thenReturn(Optional.of(membership));
  }

  private void mockBranchAccess(TenantRole role) {
    mockActiveUser();
    mockActiveTenant();

    TenantMembership membership = mock(TenantMembership.class);
    when(membership.getStatus()).thenReturn(MembershipStatus.ACTIVE);
    when(membership.getRole()).thenReturn(role);
    when(membership.getId()).thenReturn(TENANT_MEMBERSHIP_ID);

    when(tenantMembershipRepository.findByTenantIdAndUserId(TENANT_ID, USER_ID))
        .thenReturn(Optional.of(membership));

    when(branchRepository.findByTenantIdAndId(TENANT_ID, BRANCH_ID))
        .thenReturn(Optional.of(Branch.create(TENANT_ID, "店舗A", null)));
  }

  private void mockActiveBranchMembership(BranchRole role) {
    BranchMembership membership =
        BranchMembership.assign(TENANT_ID, BRANCH_ID, TENANT_MEMBERSHIP_ID, role, JOINED_AT);

    when(branchMembershipRepository.findByTenantIdAndBranchIdAndTenantMembershipId(
            TENANT_ID, BRANCH_ID, TENANT_MEMBERSHIP_ID))
        .thenReturn(Optional.of(membership));
  }

  private void mockMissingBranchMembership() {
    when(branchMembershipRepository.findByTenantIdAndBranchIdAndTenantMembershipId(
            TENANT_ID, BRANCH_ID, TENANT_MEMBERSHIP_ID))
        .thenReturn(Optional.empty());
  }

  private void mockInactiveBranchMembership() {
    BranchMembership membership =
        BranchMembership.assign(
            TENANT_ID, BRANCH_ID, TENANT_MEMBERSHIP_ID, BranchRole.STAFF, JOINED_AT);
    membership.unassign(JOINED_AT.plusDays(1));

    when(branchMembershipRepository.findByTenantIdAndBranchIdAndTenantMembershipId(
            TENANT_ID, BRANCH_ID, TENANT_MEMBERSHIP_ID))
        .thenReturn(Optional.of(membership));
  }

  private void assertTenantAccessRejected(OrganizationErrorCode errorCode) {
    assertThatThrownBy(() -> membershipAccessService.requireTenant(USER_ID, TENANT_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(errorCode));
  }

  private void assertBranchAccess(BranchAction action, String expected) {
    if ("ALLOWED".equals(expected)) {
      assertThatCode(
              () -> membershipAccessService.requireBranch(USER_ID, TENANT_ID, BRANCH_ID, action))
          .doesNotThrowAnyException();
      return;
    }

    assertThatThrownBy(
            () -> membershipAccessService.requireBranch(USER_ID, TENANT_ID, BRANCH_ID, action))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.valueOf(expected)));
  }

  @Test
  void permissionQueryAllowsHqAdminReview() {
    mockBranchAccess(TenantRole.HQ_ADMIN);

    assertThat(
            membershipAccessService.canAccessBranch(
                USER_ID, TENANT_ID, BRANCH_ID, BranchAction.REVIEW_TASK))
        .isTrue();
  }

  @Test
  void permissionQueryAllowsManagerReview() {
    mockBranchAccess(TenantRole.MEMBER);
    mockActiveBranchMembership(BranchRole.MANAGER);

    assertThat(
            membershipAccessService.canAccessBranch(
                USER_ID, TENANT_ID, BRANCH_ID, BranchAction.REVIEW_TASK))
        .isTrue();
  }

  @Test
  void permissionQueryDeniesStaffReview() {
    mockBranchAccess(TenantRole.MEMBER);
    mockActiveBranchMembership(BranchRole.STAFF);

    assertThat(
            membershipAccessService.canAccessBranch(
                USER_ID, TENANT_ID, BRANCH_ID, BranchAction.REVIEW_TASK))
        .isFalse();
  }

  @Test
  void permissionQueryDeniesInactiveBranchMembership() {
    mockBranchAccess(TenantRole.MEMBER);
    mockInactiveBranchMembership();

    assertThat(
            membershipAccessService.canAccessBranch(
                USER_ID, TENANT_ID, BRANCH_ID, BranchAction.REVIEW_TASK))
        .isFalse();
  }

  @Test
  void permissionQueryDeniesMissingBranch() {
    mockActiveUser();
    mockActiveTenant();
    mockActiveTenantMembership(TenantRole.HQ_ADMIN);

    when(branchRepository.findByTenantIdAndId(TENANT_ID, BRANCH_ID)).thenReturn(Optional.empty());

    assertThat(
            membershipAccessService.canAccessBranch(
                USER_ID, TENANT_ID, BRANCH_ID, BranchAction.REVIEW_TASK))
        .isFalse();
  }

  @Test
  void permissionQueryPropagatesUnexpectedInfrastructureFailure() {
    IllegalStateException failure = new IllegalStateException("Repository unavailable");

    when(userRepository.findById(USER_ID)).thenThrow(failure);

    assertThatThrownBy(
            () ->
                membershipAccessService.canAccessBranch(
                    USER_ID, TENANT_ID, BRANCH_ID, BranchAction.REVIEW_TASK))
        .isSameAs(failure);
  }
}
