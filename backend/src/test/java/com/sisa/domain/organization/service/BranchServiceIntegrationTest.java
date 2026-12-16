package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.organization.dto.response.BranchResponse;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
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
