package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;

import com.sisa.domain.organization.dto.response.MembershipResponse;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.MembershipStatus;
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
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class MembershipQueryServiceIntegrationTest {

  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 13, 9, 0);

  @Autowired private MembershipQueryService membershipQueryService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private BranchMembershipRepository branchMembershipRepository;
  @Autowired private EntityManager entityManager;

  @Test
  void listsCompanyMembershipsForHqAdminAndManagedBranchMembershipsForManager() {
    Tenant tenant = createTenant("A会社");
    Branch managedBranch = createBranch(tenant, "新宿店");
    Branch otherBranch = createBranch(tenant, "渋谷店");

    User admin = createUser("admin@example.com");
    User manager = createUser("manager@example.com");
    User staff = createUser("staff@example.com");
    User otherStaff = createUser("other-staff@example.com");

    TenantMembership adminMembership = createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    TenantMembership managerMembership = createMembership(tenant, manager, TenantRole.MEMBER);
    TenantMembership staffMembership = createMembership(tenant, staff, TenantRole.MEMBER);
    TenantMembership otherStaffMembership = createMembership(tenant, otherStaff, TenantRole.MEMBER);

    assign(tenant, managedBranch, managerMembership, BranchRole.MANAGER);
    assign(tenant, managedBranch, staffMembership, BranchRole.STAFF);
    assign(tenant, otherBranch, otherStaffMembership, BranchRole.STAFF);

    flushAndClear();

    Page<TenantMembership> adminPage =
        membershipQueryService.list(
            admin.getId(), tenant.getId(), null, MembershipStatus.ACTIVE, 0, 4);
    Page<TenantMembership> managerPage =
        membershipQueryService.list(
            manager.getId(), tenant.getId(), managedBranch.getId(), MembershipStatus.ACTIVE, 0, 2);

    assertThat(adminPage.getContent())
        .extracting(TenantMembership::getId)
        .containsExactly(
            adminMembership.getId(),
            managerMembership.getId(),
            staffMembership.getId(),
            otherStaffMembership.getId());
    assertThat(adminPage.getTotalElements()).isEqualTo(4L);

    assertThat(managerPage.getContent())
        .extracting(TenantMembership::getId)
        .containsExactly(managerMembership.getId(), staffMembership.getId());
    assertThat(managerPage.getTotalElements()).isEqualTo(2L);
  }

  @Test
  void rejectsStaffListingForManagerWithoutAssignmentToRequestedBranch() {
    Tenant tenant = createTenant("A会社");
    Branch managedBranch = createBranch(tenant, "新宿店");
    Branch requestedBranch = createBranch(tenant, "渋谷店");

    User manager = createUser("manager@example.com");
    User otherStaff = createUser("other-staff@example.com");
    TenantMembership managerMembership = createMembership(tenant, manager, TenantRole.MEMBER);
    TenantMembership otherStaffMembership = createMembership(tenant, otherStaff, TenantRole.MEMBER);

    assign(tenant, managedBranch, managerMembership, BranchRole.MANAGER);
    assign(tenant, requestedBranch, otherStaffMembership, BranchRole.STAFF);

    flushAndClear();

    assertThatThrownBy(
            () ->
                membershipQueryService.list(
                    manager.getId(),
                    tenant.getId(),
                    requestedBranch.getId(),
                    MembershipStatus.ACTIVE,
                    0,
                    10))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  @Test
  void rejectsStaffListingForStaffAssignedToRequestedBranch() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");

    User staff = createUser("staff@example.com");
    TenantMembership membership = createMembership(tenant, staff, TenantRole.MEMBER);
    assign(tenant, branch, membership, BranchRole.STAFF);

    flushAndClear();

    assertThatThrownBy(
            () ->
                membershipQueryService.list(
                    staff.getId(), tenant.getId(), branch.getId(), MembershipStatus.ACTIVE, 0, 10))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));
  }

  @Test
  void rejectsStaffListingForBranchInAnotherTenant() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");
    Branch branchB = createBranch(tenantB, "横浜店");

    User admin = createUser("admin@example.com");
    createMembership(tenantA, admin, TenantRole.HQ_ADMIN);

    User staffB = createUser("staff-b@example.com");
    TenantMembership membershipB = createMembership(tenantB, staffB, TenantRole.MEMBER);
    assign(tenantB, branchB, membershipB, BranchRole.STAFF);

    flushAndClear();

    assertThatThrownBy(
            () ->
                membershipQueryService.list(
                    admin.getId(),
                    tenantA.getId(),
                    branchB.getId(),
                    MembershipStatus.ACTIVE,
                    0,
                    10))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));
  }

  @Test
  void showsStaffDisplayNameAndOnlyRequestedBranchAssignmentToManager() {
    Tenant tenant = createTenant("A会社");
    Branch managedBranch = createBranch(tenant, "新宿店");
    Branch otherBranch = createBranch(tenant, "渋谷店");

    User manager = createUser("manager@example.com");
    User staff = userRepository.save(User.createVerified("staff@example.com", "田中", JOINED_AT));

    TenantMembership managerMembership = createMembership(tenant, manager, TenantRole.MEMBER);
    TenantMembership staffMembership = createMembership(tenant, staff, TenantRole.MEMBER);

    assign(tenant, managedBranch, managerMembership, BranchRole.MANAGER);
    assign(tenant, managedBranch, staffMembership, BranchRole.STAFF);
    assign(tenant, otherBranch, staffMembership, BranchRole.STAFF);

    flushAndClear();

    Page<MembershipResponse> result =
        membershipQueryService.listResponses(
            manager.getId(), tenant.getId(), managedBranch.getId(), MembershipStatus.ACTIVE, 0, 2);

    assertThat(result.getContent())
        .extracting(MembershipResponse::id)
        .containsExactly(managerMembership.getId().toString(), staffMembership.getId().toString());
    assertThat(result.getTotalElements()).isEqualTo(2L);

    assertThat(result.getContent())
        .filteredOn(response -> response.id().equals(staffMembership.getId().toString()))
        .singleElement()
        .satisfies(
            response -> {
              assertThat(response.displayName()).isEqualTo("田中");
              assertThat(response.branches())
                  .containsExactly(
                      new MembershipResponse.BranchItem(
                          managedBranch.getId().toString(),
                          BranchRole.STAFF,
                          MembershipStatus.ACTIVE));
            });
  }

  private Tenant createTenant(String name) {
    return tenantRepository.save(Tenant.create(name));
  }

  private Branch createBranch(Tenant tenant, String name) {
    return branchRepository.save(Branch.create(tenant.getId(), name, null));
  }

  private User createUser(String email) {
    return userRepository.save(User.createVerified(email, "Test User", JOINED_AT));
  }

  private TenantMembership createMembership(Tenant tenant, User user, TenantRole role) {
    return tenantMembershipRepository.save(
        TenantMembership.join(tenant.getId(), user.getId(), role, JOINED_AT));
  }

  private void assign(Tenant tenant, Branch branch, TenantMembership membership, BranchRole role) {
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), role, JOINED_AT));
  }

  private void flushAndClear() {
    entityManager.flush();
    entityManager.clear();
  }
}
