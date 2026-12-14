package com.sisa.domain.organization.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
public class BranchMembershipRepositoryTest {
  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private BranchMembershipRepository branchMembershipRepository;
  @Autowired private EntityManager entityManager;

  @Test
  void savesAndFindsBranchMembership() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    LocalDateTime assignedAt = LocalDateTime.of(2026, 12, 13, 9, 0);
    User user = userRepository.save(User.createVerified("abc@abc.com", "社員A", assignedAt));

    TenantMembership tenantMembership =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), user.getId(), TenantRole.MEMBER, assignedAt));

    BranchMembership saved =
        branchMembershipRepository.save(
            BranchMembership.assign(
                tenant.getId(),
                branch.getId(),
                tenantMembership.getId(),
                BranchRole.STAFF,
                assignedAt));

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
    assertThat(found.getAssignedAt()).isEqualTo(assignedAt);
    assertThat(found.getUnassignedAt()).isNull();
    assertThat(found.getCreatedAt()).isNotNull();
    assertThat(found.getUpdatedAt()).isAfterOrEqualTo(found.getCreatedAt());
  }

  @Test
  void unassignsAndReactivatesExistingBranchMembership() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    LocalDateTime assignedAt = LocalDateTime.of(2026, 12, 13, 9, 0);
    User user = userRepository.save(User.createVerified("abc@abc.com", "社員A", assignedAt));

    TenantMembership tenantMembership =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), user.getId(), TenantRole.MEMBER, assignedAt));

    BranchMembership saved =
        branchMembershipRepository.save(
            BranchMembership.assign(
                tenant.getId(),
                branch.getId(),
                tenantMembership.getId(),
                BranchRole.STAFF,
                assignedAt));

    Long branchMembershipId = saved.getId();

    LocalDateTime unassignedAt = assignedAt.plusDays(1);
    LocalDateTime reassignedAt = assignedAt.plusDays(2);

    saved.unassign(unassignedAt);

    entityManager.flush();
    entityManager.clear();

    BranchMembership inactive =
        branchMembershipRepository.findById(branchMembershipId).orElseThrow();

    assertThat(inactive.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    assertThat(inactive.getAssignedAt()).isEqualTo(assignedAt);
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

  @Test
  void rejectsAssignmentToBranchInAnotherTenant() {
    Tenant tenantA = tenantRepository.save(Tenant.create("A会社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B会社"));

    Branch branchB = branchRepository.save(Branch.create(tenantB.getId(), "新宿店", null));

    LocalDateTime assignedAt = LocalDateTime.of(2026, 12, 13, 9, 0);
    User user = userRepository.save(User.createVerified("abc@abc.com", "社員A", assignedAt));

    TenantMembership membershipA =
        tenantMembershipRepository.save(
            TenantMembership.join(tenantA.getId(), user.getId(), TenantRole.MEMBER, assignedAt));

    BranchMembership invalidAssignment =
        BranchMembership.assign(
            tenantA.getId(), branchB.getId(), membershipA.getId(), BranchRole.STAFF, assignedAt);

    assertThatThrownBy(() -> branchMembershipRepository.saveAndFlush(invalidAssignment))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("fk_branch_memberships_branch");
  }

  @Test
  void listsOnlyActiveBranchAssignments() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));

    Branch branchA = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch branchB = branchRepository.save(Branch.create(tenant.getId(), "新宿店B", null));

    LocalDateTime assignedAt = LocalDateTime.of(2026, 12, 13, 9, 0);
    User user = userRepository.save(User.createVerified("abc@abc.com", "社員A", assignedAt));

    TenantMembership tenantMembership =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), user.getId(), TenantRole.MEMBER, assignedAt));

    BranchMembership assigned =
        branchMembershipRepository.save(
            BranchMembership.assign(
                tenant.getId(),
                branchA.getId(),
                tenantMembership.getId(),
                BranchRole.STAFF,
                assignedAt));

    BranchMembership unassigned =
        branchMembershipRepository.save(
            BranchMembership.assign(
                tenant.getId(),
                branchB.getId(),
                tenantMembership.getId(),
                BranchRole.STAFF,
                assignedAt));

    unassigned.unassign(assignedAt);

    entityManager.flush();
    entityManager.clear();

    List<BranchMembership> result =
        branchMembershipRepository.findByTenantIdAndTenantMembershipIdAndStatus(
            tenant.getId(), tenantMembership.getId(), MembershipStatus.ACTIVE);

    assertThat(result).extracting(BranchMembership::getBranchId).containsExactly(branchA.getId());
  }

  @Test
  void excludesInactiveBranchesFromActiveAssignments() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));

    Branch branchA = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch branchB = branchRepository.save(Branch.create(tenant.getId(), "新宿店B", null));

    LocalDateTime assignedAt = LocalDateTime.of(2026, 12, 13, 9, 0);
    User user = userRepository.save(User.createVerified("abc@abc.com", "社員A", assignedAt));

    TenantMembership tenantMembership =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), user.getId(), TenantRole.MEMBER, assignedAt));

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(),
            branchA.getId(),
            tenantMembership.getId(),
            BranchRole.STAFF,
            assignedAt));

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(),
            branchB.getId(),
            tenantMembership.getId(),
            BranchRole.STAFF,
            assignedAt));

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
}
