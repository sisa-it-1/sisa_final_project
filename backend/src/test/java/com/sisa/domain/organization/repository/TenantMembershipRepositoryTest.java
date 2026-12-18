package com.sisa.domain.organization.repository;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
public class TenantMembershipRepositoryTest {
  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 13, 10, 0);

  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private BranchRepository branchRepository;
  @Autowired private BranchMembershipRepository branchMembershipRepository;

  @Test
  public void savesAndFindsMembershipByTenantAndUser() {
    Tenant tenant = createTenant("A社");
    User user = createUser("abc@abc.com", "社員A");

    TenantMembership member = createMembership(tenant, user, TenantRole.MEMBER);

    entityManager.flush();
    entityManager.clear();

    TenantMembership result =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenant.getId(), user.getId())
            .orElseThrow();

    assertThat(result.getId()).isEqualTo(member.getId());
    assertThat(result.getRole()).isEqualTo(TenantRole.MEMBER);
    assertThat(result.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(result.getJoinedAt()).isEqualTo(JOINED_AT);
    assertThat(result.getEndedAt()).isNull();
    assertThat(result.getCreatedAt()).isNotNull();
    assertThat(result.getUpdatedAt()).isAfterOrEqualTo(result.getCreatedAt());
  }

  @Test
  public void deactivatesAndReactivatesExistingMembership() {
    LocalDateTime endedAt = JOINED_AT.plusDays(1);
    Tenant tenant = createTenant("A社");
    User user = createUser("abc@abc.com", "社員A");

    TenantMembership member = createMembership(tenant, user, TenantRole.MEMBER);

    Long memberId = member.getId();

    member.deactivate(endedAt);

    entityManager.flush();
    entityManager.clear();

    TenantMembership inactive =
        tenantMembershipRepository.findByTenantIdAndId(tenant.getId(), memberId).orElseThrow();

    assertThat(inactive.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    assertThat(inactive.getEndedAt()).isEqualTo(endedAt);

    inactive.reactivate();

    entityManager.flush();
    entityManager.clear();

    TenantMembership reactivated =
        tenantMembershipRepository.findByTenantIdAndId(tenant.getId(), memberId).orElseThrow();

    assertThat(reactivated.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(reactivated.getEndedAt()).isNull();
    assertThat(reactivated.getJoinedAt()).isEqualTo(JOINED_AT);
  }

  @Test
  public void findsOnlyActiveMembershipsForUser() {
    Tenant tenantA = createTenant("A社");
    Tenant tenantB = createTenant("B社");
    Tenant tenantC = createTenant("C社");

    User user = createUser("abc@abc.com", "社員");

    createMembership(tenantA, user, TenantRole.MEMBER);
    createMembership(tenantB, user, TenantRole.MEMBER);
    TenantMembership memberC = createMembership(tenantC, user, TenantRole.MEMBER);

    memberC.deactivate(JOINED_AT.plusDays(1));

    entityManager.flush();
    entityManager.clear();

    List<TenantMembership> result = tenantMembershipRepository.findActiveByUserId(user.getId());
    assertThat(result)
        .extracting(TenantMembership::getTenantId)
        .containsExactlyInAnyOrder(tenantA.getId(), tenantB.getId());
  }

  @Test
  public void excludesMembershipsInInactiveTenants() {
    Tenant tenantA = createTenant("A社");
    Tenant tenantB = createTenant("B社");

    User user = createUser("abc@abc.com", "社員");

    createMembership(tenantA, user, TenantRole.MEMBER);
    createMembership(tenantB, user, TenantRole.MEMBER);

    entityManager.flush();

    entityManager
        .createNativeQuery("UPDATE tenants SET status = 'INACTIVE' WHERE id = :id")
        .setParameter("id", tenantB.getId())
        .executeUpdate();

    entityManager.clear();

    List<TenantMembership> result = tenantMembershipRepository.findActiveByUserId(user.getId());

    assertThat(result).extracting(TenantMembership::getTenantId).containsExactly(tenantA.getId());
  }

  @Test
  public void countsOnlyActiveAdminsWithinTenant() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");
    User userA = createUser("abc1@abc.com", "管理者A");
    User userB = createUser("abc2@abc.com", "管理者B");
    User userC = createUser("abc3@abc.com", "社員C");
    User userD = createUser("abc4@abc.com", "管理者D");

    createMembership(tenantA, userA, TenantRole.HQ_ADMIN);
    TenantMembership inactiveAdmin = createMembership(tenantA, userB, TenantRole.HQ_ADMIN);
    createMembership(tenantA, userC, TenantRole.MEMBER);
    createMembership(tenantB, userD, TenantRole.HQ_ADMIN);

    inactiveAdmin.deactivate(JOINED_AT.plusDays(1));

    entityManager.flush();

    long count =
        tenantMembershipRepository.countByTenantIdAndStatusAndRole(
            tenantA.getId(), MembershipStatus.ACTIVE, TenantRole.HQ_ADMIN);

    assertThat(count).isEqualTo(1L);
  }

  @Test
  void pagesOnlyActiveMembershipsInRequestedTenant() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");

    User former = createUser("former@example.com", "退職者");
    User other = createUser("other@example.com", "別会社の社員");
    User active = createUser("active@example.com", "社員");

    TenantMembership ended = createMembership(tenantA, former, TenantRole.MEMBER);
    ended.deactivate(JOINED_AT.plusDays(1));
    createMembership(tenantB, other, TenantRole.MEMBER);
    Long expectedId = createMembership(tenantA, active, TenantRole.MEMBER).getId();

    entityManager.flush();
    entityManager.clear();

    Page<TenantMembership> result =
        tenantMembershipRepository.findByTenantIdAndStatus(
            tenantA.getId(), MembershipStatus.ACTIVE, PageRequest.of(0, 1));

    assertThat(result.getContent()).extracting(TenantMembership::getId).containsExactly(expectedId);
    assertThat(result.getTotalElements()).isEqualTo(1L);
  }

  @Test
  void pagesOnlyMembersActivelyAssignedToRequestedBranch() {
    Tenant tenant = createTenant("A会社");
    Branch requested = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch other = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));

    User otherBranchUser = createUser("other@example.com", "渋谷店の社員");
    User unassignedUser = createUser("ended@example.com", "配属解除済みの社員");
    User assignedUser = createUser("assigned@example.com", "新宿店の社員");

    TenantMembership otherMembership = createMembership(tenant, otherBranchUser, TenantRole.MEMBER);
    TenantMembership unassignedMembership =
        createMembership(tenant, unassignedUser, TenantRole.MEMBER);
    TenantMembership expected = createMembership(tenant, assignedUser, TenantRole.MEMBER);

    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), other.getId(), otherMembership.getId(), BranchRole.STAFF, JOINED_AT));
    BranchMembership endedAssignment =
        branchMembershipRepository.save(
            BranchMembership.assign(
                tenant.getId(),
                requested.getId(),
                unassignedMembership.getId(),
                BranchRole.STAFF,
                JOINED_AT));
    endedAssignment.unassign(JOINED_AT.plusDays(1));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), requested.getId(), expected.getId(), BranchRole.STAFF, JOINED_AT));

    entityManager.flush();
    entityManager.clear();

    Page<TenantMembership> result =
        tenantMembershipRepository.findByTenantIdAndStatusAndActiveBranchAssignment(
            tenant.getId(), MembershipStatus.ACTIVE, requested.getId(), PageRequest.of(0, 1));

    assertThat(result.getContent())
        .extracting(TenantMembership::getId)
        .containsExactly(expected.getId());
    assertThat(result.getTotalElements()).isEqualTo(1L);
  }

  private Tenant createTenant(String name) {
    return tenantRepository.save(Tenant.create(name));
  }

  private User createUser(String email, String displayName) {
    return userRepository.save(User.createVerified(email, displayName, JOINED_AT));
  }

  private TenantMembership createMembership(Tenant tenant, User user, TenantRole role) {
    return tenantMembershipRepository.save(
        TenantMembership.join(tenant.getId(), user.getId(), role, JOINED_AT));
  }
}
