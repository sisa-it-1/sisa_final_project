package com.sisa.domain.organization.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;

import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
public class BranchMembershipRepositoryTest {
  private static final LocalDateTime ASSIGNED_AT = LocalDateTime.of(2026, 12, 13, 9, 0);
  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private BranchMembershipRepository branchMembershipRepository;
  @Autowired private EntityManager entityManager;

  //  점포 소속 저장 후 조회
  @Test
  void savesAndFindsBranchMembership() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();
    TenantMembership tenantMembership = createTenantMembership(tenant, user);
    BranchMembership saved = createBranchMembership(tenant, branch, tenantMembership);

    Long branchMembershipId = saved.getId();
    assertThat(branchMembershipId).isNotNull();

    entityManager.flush();
    entityManager.clear();

    BranchMembership found =
        branchMembershipRepository
            .findByTenantIdAndBranchIdAndTenantMembershipId(
                tenant.getId(), branch.getId(), tenantMembership.getId())
            .orElseThrow();

    assertThat(found.getId()).isEqualTo(branchMembershipId);
    assertThat(found.getRole()).isEqualTo(BranchRole.STAFF);
    assertThat(found.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(found.getAssignedAt()).isEqualTo(ASSIGNED_AT);
    assertThat(found.getUnassignedAt()).isNull();
    assertThat(found.getCreatedAt()).isNotNull();
    assertThat(found.getUpdatedAt()).isAfterOrEqualTo(found.getCreatedAt());
  }

  //  점포 소속 해제 및 재활성화 검증
  @Test
  void unassignsAndReactivatesExistingBranchMembership() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();
    TenantMembership tenantMembership = createTenantMembership(tenant, user);
    BranchMembership saved = createBranchMembership(tenant, branch, tenantMembership);

    Long branchMembershipId = saved.getId();

    LocalDateTime unassignedAt = ASSIGNED_AT.plusDays(1);
    LocalDateTime reassignedAt = ASSIGNED_AT.plusDays(2);

    saved.unassign(unassignedAt);

    entityManager.flush();
    entityManager.clear();

    BranchMembership inactive =
        branchMembershipRepository.findById(branchMembershipId).orElseThrow();

    assertThat(inactive.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    assertThat(inactive.getAssignedAt()).isEqualTo(ASSIGNED_AT);
    assertThat(inactive.getUnassignedAt()).isEqualTo(unassignedAt);

    inactive.reactivate(reassignedAt);
    entityManager.flush();
    entityManager.clear();

    BranchMembership reactivated =
        branchMembershipRepository.findById(branchMembershipId).orElseThrow();

    assertThat(reactivated.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(reactivated.getAssignedAt()).isEqualTo(reassignedAt);
    assertThat(reactivated.getUnassignedAt()).isNull();
  }

  //  다른 회사의 점포에 잘못 배정 시 DB 외래 키 제약조건으로 거부되는지 검증
  @Test
  void rejectsAssignmentToBranchInAnotherTenant() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");

    Branch branchB = createBranch(tenantB, "新宿店");

    User user = createUser();
    TenantMembership membershipA = createTenantMembership(tenantA, user);

    BranchMembership invalidAssignment =
        BranchMembership.assign(
            tenantA.getId(), branchB.getId(), membershipA.getId(), BranchRole.STAFF, ASSIGNED_AT);

    assertThatThrownBy(() -> branchMembershipRepository.saveAndFlush(invalidAssignment))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("fk_branch_memberships_branch");
  }

  // 활성 상태인 점포 소속만 조회되는지 검증
  @Test
  void listsOnlyActiveBranchAssignments() {
    Tenant tenant = createTenant("A会社");

    Branch branchA = createBranch(tenant, "新宿店");
    Branch branchB = createBranch(tenant, "新宿店B");

    User user = createUser();
    TenantMembership tenantMembership = createTenantMembership(tenant, user);

    createBranchMembership(tenant, branchA, tenantMembership);
    BranchMembership unassigned = createBranchMembership(tenant, branchB, tenantMembership);

    unassigned.unassign(ASSIGNED_AT);

    entityManager.flush();
    entityManager.clear();

    List<BranchMembership> result =
        branchMembershipRepository.findByTenantIdAndTenantMembershipIdAndStatus(
            tenant.getId(), tenantMembership.getId(), MembershipStatus.ACTIVE);

    assertThat(result).extracting(BranchMembership::getBranchId).containsExactly(branchA.getId());
  }

  //  비활성 점포가 조회 결과에서 제외되는지 검증
  @Test
  void excludesInactiveBranchesFromActiveAssignments() {
    Tenant tenant = createTenant("A会社");

    Branch branchA = createBranch(tenant, "新宿店");
    Branch branchB = createBranch(tenant, "新宿店B");

    User user = createUser();
    TenantMembership tenantMembership = createTenantMembership(tenant, user);

    createBranchMembership(tenant, branchA, tenantMembership);
    createBranchMembership(tenant, branchB, tenantMembership);

    entityManager.flush();

    entityManager
        .createNativeQuery("UPDATE branches SET status = 'INACTIVE' WHERE id = :id")
        .setParameter("id", branchB.getId())
        .executeUpdate();

    entityManager.clear();

    List<Branch> result =
        branchMembershipRepository.findActiveBranches(tenant.getId(), tenantMembership.getId());

    assertThat(result).extracting(Branch::getId).containsExactly(branchA.getId());
  }

  //  회사 소속 비활성화 시 조회가 되지 않는지 검증
  @Test
  void excludesBranchesWhenTenantMembershipIsInactive() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();
    TenantMembership tenantMembership = createTenantMembership(tenant, user);

    createBranchMembership(tenant, branch, tenantMembership);

    tenantMembership.deactivate(ASSIGNED_AT.plusDays(1));

    entityManager.flush();
    entityManager.clear();

    List<Branch> result =
        branchMembershipRepository.findActiveBranches(tenant.getId(), tenantMembership.getId());

    assertThat(result).isEmpty();
  }

  //  회사가 비활성화 된 경우 조회가 되지 않는지 검증
  @Test
  void excludesBranchesWhenTenantIsInactive() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();
    TenantMembership tenantMembership = createTenantMembership(tenant, user);

    createBranchMembership(tenant, branch, tenantMembership);

    entityManager.flush();

    entityManager
        .createNativeQuery("UPDATE tenants SET status = 'INACTIVE' WHERE id = :id")
        .setParameter("id", tenant.getId())
        .executeUpdate();

    entityManager.clear();

    List<Branch> result =
        branchMembershipRepository.findActiveBranches(tenant.getId(), tenantMembership.getId());

    assertThat(result).isEmpty();
  }

  //  점포 소속 비활성화 시 조회가 되지 않는지 검증
  @Test
  void excludesInactiveBranchMemberships() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();
    TenantMembership tenantMembership = createTenantMembership(tenant, user);
    BranchMembership assignment = createBranchMembership(tenant, branch, tenantMembership);

    assignment.unassign(ASSIGNED_AT.plusDays(1));

    entityManager.flush();
    entityManager.clear();

    List<Branch> result =
        branchMembershipRepository.findActiveBranches(tenant.getId(), tenantMembership.getId());

    assertThat(result).isEmpty();
  }

  //  다른 회사에서의 점포 조회 방지 검증
  @Test
  void doesNotReturnBranchesFromAnotherTenant() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");

    Branch branchA = createBranch(tenantA, "新宿店");
    Branch branchB = createBranch(tenantB, "渋谷店");

    User user = createUser();

    TenantMembership membershipA = createTenantMembership(tenantA, user);
    TenantMembership membershipB = createTenantMembership(tenantB, user);

    createBranchMembership(tenantA, branchA, membershipA);
    createBranchMembership(tenantB, branchB, membershipB);

    entityManager.flush();
    entityManager.clear();

    assertThat(branchMembershipRepository.findActiveBranches(tenantA.getId(), membershipA.getId()))
        .extracting(Branch::getId)
        .containsExactly(branchA.getId());

    assertThat(branchMembershipRepository.findActiveBranches(tenantB.getId(), membershipB.getId()))
        .extracting(Branch::getId)
        .containsExactly(branchB.getId());

    assertThat(branchMembershipRepository.findActiveBranches(tenantA.getId(), membershipB.getId()))
        .isEmpty();

    assertThat(branchMembershipRepository.findActiveBranches(tenantB.getId(), membershipA.getId()))
        .isEmpty();
  }

  @Test
  void pagesOnlyAccessibleBranchesAndCountsOnlyThoseBranches() {
    Tenant tenant = createTenant("A会社");
    User user = createUser();
    TenantMembership membership = createTenantMembership(tenant, user);

    Branch first = createBranch(tenant, "新宿店");
    Branch unassigned = createBranch(tenant, "渋谷店");
    Branch second = createBranch(tenant, "池袋店");

    createBranchMembership(tenant, first, membership);
    createBranchMembership(tenant, second, membership);

    entityManager.flush();
    entityManager.clear();

    Page<Branch> firstPage =
        branchMembershipRepository.findActiveBranchesPage(
            tenant.getId(), membership.getId(), PageRequest.of(0, 1));
    Page<Branch> secondPage =
        branchMembershipRepository.findActiveBranchesPage(
            tenant.getId(), membership.getId(), PageRequest.of(1, 1));

    assertThat(firstPage.getContent()).extracting(Branch::getId).containsExactly(first.getId());
    assertThat(secondPage.getContent()).extracting(Branch::getId).containsExactly(second.getId());
    assertThat(firstPage.getTotalElements()).isEqualTo(2L);
    assertThat(firstPage.getTotalPages()).isEqualTo(2);
  }

  private Tenant createTenant(String name) {
    return tenantRepository.save(Tenant.create(name));
  }

  private Branch createBranch(Tenant tenant, String name) {
    return branchRepository.save(Branch.create(tenant.getId(), name, null));
  }

  private User createUser() {
    return userRepository.save(User.createVerified("abc@abc.com", "社員A", ASSIGNED_AT));
  }

  private TenantMembership createTenantMembership(Tenant tenant, User user) {
    return tenantMembershipRepository.save(
        TenantMembership.join(tenant.getId(), user.getId(), TenantRole.MEMBER, ASSIGNED_AT));
  }

  private BranchMembership createBranchMembership(
      Tenant tenant, Branch branch, TenantMembership tenantMembership) {
    return branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(),
            branch.getId(),
            tenantMembership.getId(),
            BranchRole.STAFF,
            ASSIGNED_AT));
  }
}
