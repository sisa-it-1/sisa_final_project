package com.sisa.domain.organization.repository;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
public class TenantMembershipRepositoryTest {
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private EntityManager entityManager;

  @Test
  public void savesAndFindsMembershipByTenantAndUser() {
    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 13, 10, 0);
    Tenant tenant = tenantRepository.save(Tenant.create("A社"));
    User user = userRepository.save(User.createVerified("abc@abc.com", "社員A", joinedAt));

    TenantMembership member =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), user.getId(), TenantRole.MEMBER, joinedAt));

    entityManager.flush();
    entityManager.clear();

    TenantMembership result =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenant.getId(), user.getId())
            .orElseThrow();

    assertThat(result.getId()).isEqualTo(member.getId());
    assertThat(result.getRole()).isEqualTo(TenantRole.MEMBER);
    assertThat(result.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(result.getJoinedAt()).isEqualTo(joinedAt);
    assertThat(result.getEndedAt()).isNull();
    assertThat(result.getCreatedAt()).isNotNull();
    assertThat(result.getUpdatedAt()).isAfterOrEqualTo(result.getCreatedAt());
  }

  @Test
  public void deactivatesAndReactivatesExistingMembership() {
    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 13, 10, 0);
    LocalDateTime endedAt = joinedAt.plusDays(1);
    Tenant tenant = tenantRepository.save(Tenant.create("A社"));
    User user = userRepository.save(User.createVerified("abc@abc.com", "社員A", joinedAt));

    TenantMembership member =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), user.getId(), TenantRole.MEMBER, joinedAt));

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
    assertThat(reactivated.getJoinedAt()).isEqualTo(joinedAt);
  }

  @Test
  public void findsOnlyActiveMembershipsForUser() {
    Tenant tenantA = tenantRepository.save(Tenant.create("A社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B社"));
    Tenant tenantC = tenantRepository.save(Tenant.create("C社"));

    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 13, 10, 0);

    User user = userRepository.save(User.createVerified("abc@abc.com", "社員", joinedAt));

    tenantMembershipRepository.save(
        TenantMembership.join(tenantA.getId(), user.getId(), TenantRole.MEMBER, joinedAt));
    tenantMembershipRepository.save(
        TenantMembership.join(tenantB.getId(), user.getId(), TenantRole.MEMBER, joinedAt));
    TenantMembership memberC =
        tenantMembershipRepository.save(
            TenantMembership.join(tenantC.getId(), user.getId(), TenantRole.MEMBER, joinedAt));

    memberC.deactivate(joinedAt.plusDays(1));

    entityManager.flush();
    entityManager.clear();

    List<TenantMembership> result = tenantMembershipRepository.findActiveByUserId(user.getId());
    assertThat(result)
        .extracting(TenantMembership::getTenantId)
        .containsExactlyInAnyOrder(tenantA.getId(), tenantB.getId());
  }

  @Test
  public void excludesMembershipsInInactiveTenants() {
    Tenant tenantA = tenantRepository.save(Tenant.create("A社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B社"));

    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 13, 10, 0);

    User user = userRepository.save(User.createVerified("abc@abc.com", "社員", joinedAt));

    tenantMembershipRepository.save(
        TenantMembership.join(tenantA.getId(), user.getId(), TenantRole.MEMBER, joinedAt));
    tenantMembershipRepository.save(
        TenantMembership.join(tenantB.getId(), user.getId(), TenantRole.MEMBER, joinedAt));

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
    Tenant tenantA = tenantRepository.save(Tenant.create("A会社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B会社"));
    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 13, 10, 0);
    User userA = userRepository.save(User.createVerified("abc1@abc.com", "管理者A", joinedAt));
    User userB = userRepository.save(User.createVerified("abc2@abc.com", "管理者B", joinedAt));
    User userC = userRepository.save(User.createVerified("abc3@abc.com", "社員C", joinedAt));
    User userD = userRepository.save(User.createVerified("abc4@abc.com", "管理者D", joinedAt));

    tenantMembershipRepository.save(
        TenantMembership.join(tenantA.getId(), userA.getId(), TenantRole.HQ_ADMIN, joinedAt));
    TenantMembership inactiveAdmin =
        tenantMembershipRepository.save(
            TenantMembership.join(tenantA.getId(), userB.getId(), TenantRole.HQ_ADMIN, joinedAt));
    tenantMembershipRepository.save(
        TenantMembership.join(tenantA.getId(), userC.getId(), TenantRole.MEMBER, joinedAt));
    tenantMembershipRepository.save(
        TenantMembership.join(tenantB.getId(), userD.getId(), TenantRole.HQ_ADMIN, joinedAt));

    inactiveAdmin.deactivate(joinedAt.plusDays(1));

    entityManager.flush();

    long count =
        tenantMembershipRepository.countByTenantIdAndStatusAndRole(
            tenantA.getId(), MembershipStatus.ACTIVE, TenantRole.HQ_ADMIN);

    assertThat(count).isEqualTo(1L);
  }
}
