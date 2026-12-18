package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.organization.dto.response.BranchResponse;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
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
public class BranchServiceIntegrationTest {

  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 13, 9, 0);

  @Autowired private BranchService branchService;
  @Autowired private BranchRepository branchRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private BranchMembershipRepository branchMembershipRepository;

  @Test
  void createsBranchAsHqAdmin() {
    Tenant tenant = createTenant("A社");
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    BranchResponse response =
        branchService.create(admin.getId(), tenant.getId(), "  新宿店  ", "東京都新宿区");

    flushAndClear();

    Branch saved =
        branchRepository
            .findByTenantIdAndId(tenant.getId(), Long.valueOf(response.id()))
            .orElseThrow();

    assertThat(response.name()).isEqualTo("新宿店");
    assertThat(response.address()).isEqualTo("東京都新宿区");
    assertThat(response.status()).isEqualTo(OrganizationStatus.ACTIVE);

    assertThat(saved.getTenantId()).isEqualTo(tenant.getId());
    assertThat(saved.getName()).isEqualTo("新宿店");
    assertThat(saved.getAddress()).isEqualTo("東京都新宿区");
    assertThat(saved.getStatus()).isEqualTo(OrganizationStatus.ACTIVE);
  }

  @Test
  void rejectsBranchCreationByMember() {
    Tenant tenant = createTenant("A社");
    User member = createUser("member@example.com");
    createMembership(tenant, member, TenantRole.MEMBER);

    assertThatThrownBy(() -> branchService.create(member.getId(), tenant.getId(), "新宿店", null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));
  }

  @Test
  void rejectsBranchCreationByUserFromAnotherTenant() {
    Tenant tenant = createTenant("A社");
    Tenant otherTenant = createTenant("B社");
    User admin = createUser("admin@example.com");
    createMembership(otherTenant, admin, TenantRole.HQ_ADMIN);

    assertThatThrownBy(() -> branchService.create(admin.getId(), tenant.getId(), "新宿店", null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  @Test
  void rejectsBranchCreationWithInactiveTenantMembership() {
    Tenant tenant = createTenant("A社");
    User admin = createUser("admin@example.com");

    TenantMembership membership = createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    membership.deactivate(JOINED_AT.plusDays(1));

    flushAndClear();

    assertThatThrownBy(() -> branchService.create(admin.getId(), tenant.getId(), "新宿店", null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  @Test
  void rejectsDuplicateBranchNameWithinSameTenant() {
    Tenant tenant = createTenant("A社");
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    branchService.create(admin.getId(), tenant.getId(), "新宿店", null);

    assertThatThrownBy(() -> branchService.create(admin.getId(), tenant.getId(), "新宿店", null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.BRANCH_CONFLICT));
  }

  @Test
  void rejectsDuplicateBranchNameAfterNormalization() {
    Tenant tenant = createTenant("A社");
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    branchService.create(admin.getId(), tenant.getId(), "新宿店", null);

    assertThatThrownBy(() -> branchService.create(admin.getId(), tenant.getId(), "  新宿店  ", null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.BRANCH_CONFLICT));
  }

  @Test
  void allowsSameBranchNameAcrossDifferentTenants() {
    Tenant tenantA = createTenant("A社");
    Tenant tenantB = createTenant("B社");

    User adminA = createUser("admin-a@example.com");
    User adminB = createUser("admin-b@example.com");

    createMembership(tenantA, adminA, TenantRole.HQ_ADMIN);
    createMembership(tenantB, adminB, TenantRole.HQ_ADMIN);

    BranchResponse responseA = branchService.create(adminA.getId(), tenantA.getId(), "新宿店", null);
    BranchResponse responseB = branchService.create(adminB.getId(), tenantB.getId(), "新宿店", null);

    flushAndClear();

    assertThat(responseA.id()).isNotEqualTo(responseB.id());
    assertThat(responseA.name()).isEqualTo(responseB.name());

    assertThat(branchRepository.findByTenantIdAndId(tenantA.getId(), Long.valueOf(responseA.id())))
        .isPresent();

    assertThat(branchRepository.findByTenantIdAndId(tenantB.getId(), Long.valueOf(responseB.id())))
        .isPresent();
  }

  @Test
  void listsAllActiveBranchesForHqAdminAndOnlyAssignedBranchesForMember() {
    Tenant tenant = createTenant("A会社");
    User admin = createUser("admin@example.com");
    User member = createUser("member@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    TenantMembership membership = createMembership(tenant, member, TenantRole.MEMBER);

    Branch first = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch assigned = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), assigned.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));

    flushAndClear();

    Page<BranchResponse> adminPage = branchService.list(admin.getId(), tenant.getId(), 0, 2);
    Page<BranchResponse> memberPage = branchService.list(member.getId(), tenant.getId(), 0, 2);

    assertThat(adminPage.getContent())
        .extracting(BranchResponse::id)
        .containsExactly(first.getId().toString(), assigned.getId().toString());
    assertThat(adminPage.getTotalElements()).isEqualTo(2L);

    assertThat(memberPage.getContent())
        .extracting(BranchResponse::id)
        .containsExactly(assigned.getId().toString());
    assertThat(memberPage.getTotalElements()).isEqualTo(1L);
  }

  @Test
  void excludesInactiveAndOtherTenantBranchesFromPageAndTotal() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");
    User admin = createUser("admin@example.com");
    User member = createUser("member@example.com");
    createMembership(tenantA, admin, TenantRole.HQ_ADMIN);
    TenantMembership membershipA = createMembership(tenantA, member, TenantRole.MEMBER);
    TenantMembership membershipB = createMembership(tenantB, member, TenantRole.MEMBER);

    Branch inactive = branchRepository.save(Branch.create(tenantA.getId(), "旧店舗", null));
    Branch otherTenant = branchRepository.save(Branch.create(tenantB.getId(), "横浜店", null));
    Branch expected = branchRepository.save(Branch.create(tenantA.getId(), "新宿店", null));

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenantA.getId(), inactive.getId(), membershipA.getId(), BranchRole.STAFF, JOINED_AT));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenantB.getId(),
            otherTenant.getId(),
            membershipB.getId(),
            BranchRole.STAFF,
            JOINED_AT));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenantA.getId(), expected.getId(), membershipA.getId(), BranchRole.STAFF, JOINED_AT));

    entityManager.flush();
    entityManager
        .createNativeQuery("UPDATE branches SET status = 'INACTIVE' WHERE id = :id")
        .setParameter("id", inactive.getId())
        .executeUpdate();
    entityManager.clear();

    Page<BranchResponse> adminPage = branchService.list(admin.getId(), tenantA.getId(), 0, 1);
    Page<BranchResponse> memberPage = branchService.list(member.getId(), tenantA.getId(), 0, 1);

    assertThat(adminPage.getContent())
        .extracting(BranchResponse::id)
        .containsExactly(expected.getId().toString());
    assertThat(adminPage.getTotalElements()).isEqualTo(1L);

    assertThat(memberPage.getContent())
        .extracting(BranchResponse::id)
        .containsExactly(expected.getId().toString());
    assertThat(memberPage.getTotalElements()).isEqualTo(1L);
  }

  @Test
  void returnsEmptyPageForMemberWithoutBranchAssignments() {
    Tenant tenant = createTenant("A会社");
    User member = createUser("member@example.com");
    createMembership(tenant, member, TenantRole.MEMBER);
    branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));

    flushAndClear();

    Page<BranchResponse> result = branchService.list(member.getId(), tenant.getId(), 0, 10);

    assertThat(result.getContent()).isEmpty();
    assertThat(result.getTotalElements()).isZero();
  }

  @Test
  void rejectsBranchListWhenTenantMembershipIsInactive() {
    Tenant tenant = createTenant("A会社");
    User member = createUser("member@example.com");
    TenantMembership membership = createMembership(tenant, member, TenantRole.MEMBER);
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));

    entityManager.flush();

    assertThat(branchService.list(member.getId(), tenant.getId(), 0, 10).getContent())
        .extracting(BranchResponse::id)
        .containsExactly(branch.getId().toString());

    membership.deactivate(JOINED_AT.plusDays(1));
    flushAndClear();

    assertThatThrownBy(() -> branchService.list(member.getId(), tenant.getId(), 0, 10))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  @Test
  void updatesBranchAddressWhenNewAddressIsProvided() {
    Tenant tenant = createTenant("A会社");
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    String branchName = "新宿店";
    String newAddress = "東京都新宿区西新宿";
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), branchName, "東京都新宿区"));
    Long branchId = branch.getId();

    flushAndClear();

    BranchResponse result =
        branchService.update(admin.getId(), tenant.getId(), branchId, branchName, true, newAddress);

    flushAndClear();

    Branch saved = branchRepository.findByTenantIdAndId(tenant.getId(), branchId).orElseThrow();

    assertThat(result.address()).isEqualTo(newAddress);
    assertThat(saved.getAddress()).isEqualTo(newAddress);
    assertThat(saved.getName()).isEqualTo(branchName);
  }

  @Test
  void rejectsBranchUpdateByMemberAssignedToIt() {
    Tenant tenant = createTenant("A会社");
    User member = createUser("member@example.com");
    TenantMembership membership = createMembership(tenant, member, TenantRole.MEMBER);

    String originalName = "新宿店";
    String originalAddress = "東京都新宿区";
    Branch branch =
        branchRepository.save(Branch.create(tenant.getId(), originalName, originalAddress));
    Long branchId = branch.getId();

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branchId, membership.getId(), BranchRole.STAFF, JOINED_AT));

    flushAndClear();

    assertThatThrownBy(
            () ->
                branchService.update(
                    member.getId(), tenant.getId(), branchId, "新宿駅前店", true, "東京都新宿区西新宿"))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));

    flushAndClear();

    Branch saved = branchRepository.findByTenantIdAndId(tenant.getId(), branchId).orElseThrow();
    assertThat(saved.getName()).isEqualTo(originalName);
    assertThat(saved.getAddress()).isEqualTo(originalAddress);
  }

  @Test
  void rejectsBranchUpdateForBranchInAnotherTenant() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");
    User admin = createUser("admin@example.com");
    createMembership(tenantA, admin, TenantRole.HQ_ADMIN);

    String originalName = "横浜店";
    String originalAddress = "神奈川県横浜市";
    Branch branchB =
        branchRepository.save(Branch.create(tenantB.getId(), originalName, originalAddress));
    Long branchId = branchB.getId();

    flushAndClear();

    assertThatThrownBy(
            () ->
                branchService.update(admin.getId(), tenantA.getId(), branchId, "横浜駅前店", true, null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));

    flushAndClear();

    Branch saved = branchRepository.findByTenantIdAndId(tenantB.getId(), branchId).orElseThrow();
    assertThat(saved.getName()).isEqualTo(originalName);
    assertThat(saved.getAddress()).isEqualTo(originalAddress);
  }

  @Test
  void rejectsBranchUpdateWhenNameBelongsToAnotherBranchInSameTenant() {
    Tenant tenant = createTenant("A会社");
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch target = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    Long branchId = target.getId();

    flushAndClear();

    assertThatThrownBy(
            () ->
                branchService.update(
                    admin.getId(), tenant.getId(), branchId, "  新宿店  ", false, null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.BRANCH_CONFLICT));
  }

  @Test
  void getsActiveBranchForHqAdminWithoutBranchAssignment() {
    Tenant tenant = createTenant("A会社");
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", "東京都新宿区"));
    Long branchId = branch.getId();

    flushAndClear();

    BranchResponse result = branchService.get(admin.getId(), tenant.getId(), branchId);

    assertThat(result.id()).isEqualTo(branchId.toString());
    assertThat(result.name()).isEqualTo("新宿店");
    assertThat(result.address()).isEqualTo("東京都新宿区");
    assertThat(result.status()).isEqualTo(OrganizationStatus.ACTIVE);
  }

  @Test
  void getsActiveBranchForMemberAssignedToIt() {
    Tenant tenant = createTenant("A会社");
    User member = createUser("member@example.com");
    TenantMembership membership = createMembership(tenant, member, TenantRole.MEMBER);

    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    Long branchId = branch.getId();

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branchId, membership.getId(), BranchRole.STAFF, JOINED_AT));

    flushAndClear();

    BranchResponse result = branchService.get(member.getId(), tenant.getId(), branchId);

    assertThat(result.id()).isEqualTo(branchId.toString());
    assertThat(result.name()).isEqualTo("渋谷店");
    assertThat(result.address()).isNull();
    assertThat(result.status()).isEqualTo(OrganizationStatus.ACTIVE);
  }

  @Test
  void rejectsBranchDetailWhenMemberIsNotAssignedToRequestedBranch() {
    Tenant tenant = createTenant("A会社");
    User member = createUser("member@example.com");
    TenantMembership membership = createMembership(tenant, member, TenantRole.MEMBER);

    Branch assigned = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch requested = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), assigned.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));

    flushAndClear();

    assertThatThrownBy(() -> branchService.get(member.getId(), tenant.getId(), requested.getId()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  @Test
  void rejectsBranchDetailForBranchInAnotherTenant() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");
    User admin = createUser("admin@example.com");
    createMembership(tenantA, admin, TenantRole.HQ_ADMIN);

    Branch branchB = branchRepository.save(Branch.create(tenantB.getId(), "横浜店", null));

    flushAndClear();

    assertThatThrownBy(() -> branchService.get(admin.getId(), tenantA.getId(), branchB.getId()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));
  }

  @Test
  void updatesBranchNameAndKeepsAddressWhenOmitted() {
    Tenant tenant = createTenant("A会社");
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    String originalAddress = "東京都新宿区";
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", originalAddress));
    Long branchId = branch.getId();

    flushAndClear();

    BranchResponse result =
        branchService.update(admin.getId(), tenant.getId(), branchId, "新宿駅前店", false, null);

    flushAndClear();

    Branch saved = branchRepository.findByTenantIdAndId(tenant.getId(), branchId).orElseThrow();

    assertThat(result.name()).isEqualTo("新宿駅前店");
    assertThat(result.address()).isEqualTo(originalAddress);
    assertThat(saved.getName()).isEqualTo("新宿駅前店");
    assertThat(saved.getAddress()).isEqualTo(originalAddress);
  }

  @Test
  void clearsBranchAddressWhenExplicitlyNull() {
    Tenant tenant = createTenant("A会社");
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    String branchName = "新宿店";
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), branchName, "東京都新宿区"));
    Long branchId = branch.getId();

    flushAndClear();

    BranchResponse result =
        branchService.update(admin.getId(), tenant.getId(), branchId, branchName, true, null);

    flushAndClear();

    Branch saved = branchRepository.findByTenantIdAndId(tenant.getId(), branchId).orElseThrow();

    assertThat(result.address()).isNull();
    assertThat(saved.getAddress()).isNull();
    assertThat(saved.getName()).isEqualTo(branchName);
  }

  private Tenant createTenant(String name) {
    return tenantRepository.save(Tenant.create(name));
  }

  private User createUser(String email) {
    return userRepository.save(User.createVerified(email, "Test User", JOINED_AT));
  }

  private TenantMembership createMembership(Tenant tenant, User user, TenantRole role) {
    return tenantMembershipRepository.save(
        TenantMembership.join(tenant.getId(), user.getId(), role, JOINED_AT));
  }

  private void flushAndClear() {
    entityManager.flush();
    entityManager.clear();
  }
}
