package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.sisa.domain.organization.dto.response.MyTenantsResponse;
import com.sisa.domain.organization.dto.response.TenantResponse;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class TenantServiceIntegrationTest {

  @Autowired private TenantService tenantService;
  @Autowired private MembershipQueryService membershipQueryService;
  @Autowired private UserRepository userRepository;
  @Autowired private TenantRepository tenantRepository;
  @MockitoSpyBean private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  void createsTenantWithActiveHqAdminMembership() {
    User creator =
        userRepository.save(
            User.createVerified(
                "creator@example.com", "管理者", LocalDateTime.of(2026, 12, 15, 9, 0)));

    Long tenantId = tenantService.create(creator.getId(), "  A会社  ").getId();

    entityManager.flush();
    entityManager.clear();

    Tenant tenant = tenantRepository.findById(tenantId).orElseThrow();
    TenantMembership membership =
        tenantMembershipRepository.findByTenantIdAndUserId(tenantId, creator.getId()).orElseThrow();

    assertThat(tenant.getName()).isEqualTo("A会社");
    assertThat(tenant.getStatus()).isEqualTo(OrganizationStatus.ACTIVE);
    assertThat(membership.getRole()).isEqualTo(TenantRole.HQ_ADMIN);
    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
  }

  @Test
  void listsOnlyTheUsersActiveMembershipsInActiveTenants() {
    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 15, 9, 0);
    User creator = userRepository.save(User.createVerified("member@example.com", "社員", joinedAt));
    User otherUser =
        userRepository.save(User.createVerified("other@example.com", "別の社員", joinedAt));

    Tenant tenantA = tenantService.create(creator.getId(), "A会社");
    Tenant tenantB = tenantService.create(otherUser.getId(), "B会社");
    TenantMembership membershipB =
        tenantMembershipRepository.save(
            TenantMembership.join(tenantB.getId(), creator.getId(), TenantRole.MEMBER, joinedAt));

    Tenant endedTenant = tenantRepository.save(Tenant.create("所属解除"));
    TenantMembership endedMembership =
        tenantMembershipRepository.save(
            TenantMembership.join(
                endedTenant.getId(), creator.getId(), TenantRole.MEMBER, joinedAt));
    endedMembership.deactivate(endedMembership.getJoinedAt().plusDays(1));

    Tenant inactiveTenant = tenantRepository.save(Tenant.create("無効な会社"));
    tenantMembershipRepository.save(
        TenantMembership.join(
            inactiveTenant.getId(), creator.getId(), TenantRole.MEMBER, joinedAt));
    Tenant otherTenant = tenantRepository.save(Tenant.create("別の会社"));
    tenantMembershipRepository.save(
        TenantMembership.join(otherTenant.getId(), otherUser.getId(), TenantRole.MEMBER, joinedAt));
    entityManager.flush();
    jdbcTemplate.update(
        "UPDATE tenants SET status = 'INACTIVE' WHERE id = ?", inactiveTenant.getId());
    entityManager.clear();

    TenantMembership membershipA =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenantA.getId(), creator.getId())
            .orElseThrow();

    assertThat(membershipQueryService.findMyTenants(creator.getId()).items())
        .containsExactly(
            new MyTenantsResponse.Item(
                tenantA.getId().toString(),
                "A会社",
                membershipA.getId().toString(),
                TenantRole.HQ_ADMIN),
            new MyTenantsResponse.Item(
                tenantB.getId().toString(),
                "B会社",
                membershipB.getId().toString(),
                TenantRole.MEMBER));
  }

  @Test
  void returnsAnEmptyListForAUserWithoutMemberships() {
    User user =
        userRepository.save(
            User.createVerified(
                "unaffiliated@example.com", "社員", LocalDateTime.of(2026, 12, 15, 9, 0)));

    assertThat(membershipQueryService.findMyTenants(user.getId()).items()).isEmpty();
  }

  @Test
  void getsCurrentTenantForAnActiveMember() {
    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 15, 9, 0);
    User admin = userRepository.save(User.createVerified("admin@example.com", "管理者", joinedAt));
    User member = userRepository.save(User.createVerified("staff@example.com", "社員", joinedAt));
    Tenant tenant = tenantService.create(admin.getId(), "A会社");
    tenantMembershipRepository.save(
        TenantMembership.join(tenant.getId(), member.getId(), TenantRole.MEMBER, joinedAt));
    entityManager.flush();
    entityManager.clear();

    assertThat(tenantService.getCurrent(member.getId(), tenant.getId()))
        .isEqualTo(new TenantResponse(tenant.getId().toString(), "A会社", OrganizationStatus.ACTIVE));
  }

  @Test
  void rejectsCurrentTenantWhenUserBelongsOnlyToAnotherTenant() {
    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 15, 9, 0);
    User user = userRepository.save(User.createVerified("member@example.com", "社員", joinedAt));
    User other = userRepository.save(User.createVerified("other@example.com", "別の社員", joinedAt));
    tenantService.create(user.getId(), "A会社");
    Tenant otherTenant = tenantService.create(other.getId(), "B会社");
    entityManager.flush();
    entityManager.clear();

    assertThatThrownBy(() -> tenantService.getCurrent(user.getId(), otherTenant.getId()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  @Test
  void renamesCurrentTenantForAnActiveHqAdmin() {
    User admin = createRenameTestUser("admin@example.com");
    Tenant tenant = tenantService.create(admin.getId(), "A会社");
    Long tenantId = tenant.getId();
    entityManager.flush();
    entityManager.clear();

    TenantResponse response = tenantService.renameCurrent(admin.getId(), tenantId, "  A新会社  ");

    entityManager.flush();
    entityManager.clear();
    assertThat(response)
        .isEqualTo(new TenantResponse(tenantId.toString(), "A新会社", OrganizationStatus.ACTIVE));
    assertThat(tenantRepository.findById(tenantId).orElseThrow().getName()).isEqualTo("A新会社");
  }

  @Test
  void rejectsRenameByAnActiveMember() {
    User admin = createRenameTestUser("admin@example.com");
    User member = createRenameTestUser("member@example.com");
    Tenant tenant = tenantService.create(admin.getId(), "A会社");
    tenantMembershipRepository.save(
        TenantMembership.join(
            tenant.getId(), member.getId(), TenantRole.MEMBER, member.getEmailVerifiedAt()));
    entityManager.flush();
    entityManager.clear();

    assertRenameRejected(member, tenant, OrganizationErrorCode.FORBIDDEN);
  }

  @Test
  void rejectsRenameByAnInactiveHqAdmin() {
    User admin = createRenameTestUser("admin@example.com");
    Tenant tenant = tenantService.create(admin.getId(), "A会社");
    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenant.getId(), admin.getId())
            .orElseThrow();
    membership.deactivate(membership.getJoinedAt().plusDays(1));
    entityManager.flush();
    entityManager.clear();

    assertRenameRejected(admin, tenant, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  private User createRenameTestUser(String email) {
    return userRepository.save(
        User.createVerified(email, "社員", LocalDateTime.of(2026, 12, 15, 9, 0)));
  }

  private void assertRenameRejected(User user, Tenant tenant, OrganizationErrorCode errorCode) {
    assertThatThrownBy(() -> tenantService.renameCurrent(user.getId(), tenant.getId(), "変更後"))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(errorCode));

    entityManager.flush();
    entityManager.clear();
    assertThat(tenantRepository.findById(tenant.getId()).orElseThrow().getName()).isEqualTo("A会社");
  }

  @Test
  void allowsCreationWhenPreviousCompanyMembershipHasEnded() {
    User user = createRenameTestUser("former@example.com");
    Tenant previousTenant = tenantService.create(user.getId(), "以前の会社");
    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(previousTenant.getId(), user.getId())
            .orElseThrow();
    membership.deactivate(membership.getJoinedAt().plusDays(1));
    entityManager.flush();
    entityManager.clear();

    Tenant created = tenantService.create(user.getId(), "新しい会社");

    assertThat(created.getId()).isNotEqualTo(previousTenant.getId());
    assertThat(tenantMembershipRepository.findActiveByUserId(user.getId()))
        .extracting(TenantMembership::getTenantId)
        .containsExactly(created.getId());
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void createsOnlyOneCompanyForConcurrentRequestsByTheSameUser() throws Exception {
    String suffix = UUID.randomUUID().toString();
    User user = createRenameTestUser("creator-" + suffix + "@example.com");
    String firstName = "First " + suffix;
    String secondName = "Second " + suffix;
    CountDownLatch start = new CountDownLatch(1);

    try (var executor = Executors.newFixedThreadPool(2)) {
      var first = executor.submit(() -> createAfterSignal(start, user.getId(), firstName));
      var second = executor.submit(() -> createAfterSignal(start, user.getId(), secondName));
      start.countDown();

      assertThat(
              java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder(true, false);
      assertThat(tenantMembershipRepository.findActiveByUserId(user.getId())).hasSize(1);
      assertThat(
              jdbcTemplate.queryForObject(
                  "SELECT COUNT(*) FROM tenants WHERE name IN (?, ?)",
                  Long.class,
                  firstName,
                  secondName))
          .isEqualTo(1L);
    } finally {
      jdbcTemplate.update(
          "DELETE FROM boards WHERE tenant_id IN (SELECT id FROM tenants WHERE name IN (?, ?))",
          firstName,
          secondName);
      jdbcTemplate.update("DELETE FROM tenant_memberships WHERE user_id = ?", user.getId());
      jdbcTemplate.update("DELETE FROM tenants WHERE name IN (?, ?)", firstName, secondName);
      userRepository.deleteById(user.getId());
    }
  }

  private boolean createAfterSignal(CountDownLatch start, Long userId, String name)
      throws InterruptedException {
    if (!start.await(5, TimeUnit.SECONDS)) {
      throw new IllegalStateException("Company creation test did not start");
    }
    try {
      tenantService.create(userId, name);
      return true;
    } catch (BusinessException exception) {
      assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN);
      return false;
    }
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void rollsBackTenantWhenAdminMembershipSaveFails() {
    String suffix = UUID.randomUUID().toString();
    String tenantName = "Rollback " + suffix;
    User creator =
        userRepository.save(
            User.createVerified(
                "rollback-" + suffix + "@example.com",
                "管理者",
                LocalDateTime.of(2026, 12, 15, 9, 0)));

    try {
      doThrow(new DataIntegrityViolationException("Simulated membership save failure"))
          .when(tenantMembershipRepository)
          .save(any(TenantMembership.class));

      assertThatThrownBy(() -> tenantService.create(creator.getId(), tenantName))
          .isInstanceOf(DataIntegrityViolationException.class)
          .hasMessage("Simulated membership save failure");

      Long tenantCount =
          jdbcTemplate.queryForObject(
              "SELECT COUNT(*) FROM tenants WHERE name = ?", Long.class, tenantName);

      assertThat(tenantCount).isZero();
    } finally {
      jdbcTemplate.update("DELETE FROM tenants WHERE name = ?", tenantName);
      userRepository.deleteById(creator.getId());
    }
  }
}
