package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.sisa.domain.organization.dto.response.InvitationAcceptanceResponse;
import com.sisa.domain.organization.dto.response.InvitationResponse;
import com.sisa.domain.organization.dto.response.InvitationSummary;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.Invitation;
import com.sisa.domain.organization.entity.InvitationStatus;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.InvitationRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class InvitationServiceIntegrationTest {
  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 16, 9, 0);

  @Autowired private InvitationService invitationService;
  @Autowired private MembershipService membershipService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private BranchMembershipRepository branchMembershipRepository;
  @Autowired private InvitationRepository invitationRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  void issuesStaffInvitationAsHqAdminAndStoresTokenHash() throws NoSuchAlgorithmException {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    InvitationResponse response =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "  Staff@Example.com  ",
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);

    String prefix = "/invite#token=";
    assertThat(response.status()).isEqualTo(InvitationStatus.PENDING);
    assertThat(response.inviteUrl()).startsWith(prefix);
    String rawToken = response.inviteUrl().substring(prefix.length());
    assertThat(rawToken).matches("[A-Za-z0-9_-]{43}");
    String expectedHash =
        HexFormat.of()
            .formatHex(
                MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.US_ASCII)));

    Invitation saved = reloadInvitation(response);

    assertThat(saved.getTokenHash()).isEqualTo(expectedHash).isNotEqualTo(rawToken);
    assertThat(saved.getEmail()).isEqualTo("staff@example.com");
    assertThat(saved.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(saved.getInvitedBy()).isEqualTo(admin.getId());
    assertThat(saved.getBranchId()).isEqualTo(branch.getId());
  }

  @Test
  void allowsManagerToInviteStaffToManagedBranch() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User manager = createUser("manager@example.com");
    TenantMembership membership = createMembership(tenant, manager, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), BranchRole.MANAGER, JOINED_AT));

    InvitationResponse response =
        invitationService.issue(
            manager.getId(),
            tenant.getId(),
            "staff@example.com",
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);

    Invitation saved = reloadInvitation(response);

    assertThat(saved.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(saved.getTenantId()).isEqualTo(tenant.getId());
    assertThat(saved.getBranchId()).isEqualTo(branch.getId());
    assertThat(saved.getInvitedBy()).isEqualTo(manager.getId());
    assertThat(saved.getTenantRole()).isEqualTo(TenantRole.MEMBER);
    assertThat(saved.getBranchRole()).isEqualTo(BranchRole.STAFF);
  }

  @Test
  void rejectsManagerInvitingStaffToAnotherBranchInSameTenant() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch managedBranch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch otherBranch = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    User manager = createUser("manager@example.com");
    TenantMembership membership = createMembership(tenant, manager, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(),
            managedBranch.getId(),
            membership.getId(),
            BranchRole.MANAGER,
            JOINED_AT));
    entityManager.flush();
    entityManager.clear();

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    manager.getId(),
                    tenant.getId(),
                    "staff@example.com",
                    TenantRole.MEMBER,
                    otherBranch.getId(),
                    BranchRole.STAFF))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));

    entityManager.flush();
    entityManager.clear();
    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsManagerInvitingAnotherManagerToManagedBranch() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User manager = createUser("manager@example.com");
    TenantMembership membership = createMembership(tenant, manager, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), BranchRole.MANAGER, JOINED_AT));
    entityManager.flush();
    entityManager.clear();

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    manager.getId(),
                    tenant.getId(),
                    "new-manager@example.com",
                    TenantRole.MEMBER,
                    branch.getId(),
                    BranchRole.MANAGER))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsStaffInvitingStaffToOwnBranch() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User staff = createUser("staff@example.com");
    TenantMembership membership = createMembership(tenant, staff, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));
    entityManager.flush();
    entityManager.clear();

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    staff.getId(),
                    tenant.getId(),
                    "new-staff@example.com",
                    TenantRole.MEMBER,
                    branch.getId(),
                    BranchRole.STAFF))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsDuplicatePendingInvitationForSameTenantAndEmail() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    String email = "staff@example.com";

    InvitationResponse firstInvitation =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            email,
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);
    Invitation saved = reloadInvitation(firstInvitation);

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenant.getId(),
                    email,
                    TenantRole.MEMBER,
                    branch.getId(),
                    BranchRole.STAFF))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.INVITATION_CONFLICT));

    entityManager.flush();
    entityManager.clear();
    var pendingInvitations =
        invitationRepository.findByTenantIdAndStatus(
            tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1));
    assertThat(pendingInvitations.getTotalElements()).isEqualTo(1);
    assertThat(pendingInvitations.getContent())
        .extracting(Invitation::getId)
        .containsExactly(saved.getId());
  }

  @Test
  void allowsReissuingInvitationAfterPreviousInvitationExpires() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    String email = "staff@example.com";

    InvitationResponse firstInvitation =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            email,
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);

    Long expiredInvitationId = Long.valueOf(firstInvitation.id());

    LocalDateTime expiredAt = LocalDateTime.now(ZoneOffset.UTC).minusHours(1).withNano(0);
    LocalDateTime createdAt = expiredAt.minusHours(24);

    entityManager.flush();

    int updatedRows =
        entityManager
            .createNativeQuery(
                """
                UPDATE invitations
                SET created_at = :createdAt,
                    updated_at = :createdAt,
                    expires_at = :expiredAt
                WHERE id = :id
                """)
            .setParameter("createdAt", createdAt)
            .setParameter("expiredAt", expiredAt)
            .setParameter("id", expiredInvitationId)
            .executeUpdate();

    assertThat(updatedRows).isEqualTo(1);

    entityManager.clear();

    InvitationResponse response =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            email,
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);

    Invitation saved = reloadInvitation(response);

    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

    assertThat(saved.getId()).isNotEqualTo(expiredInvitationId);
    assertThat(saved.getEmail()).isEqualTo(email);
    assertThat(saved.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(saved.isExpired(now)).isFalse();

    Invitation previous = invitationRepository.findById(expiredInvitationId).orElseThrow();

    assertThat(previous.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(previous.getCreatedAt()).isEqualTo(createdAt);
    assertThat(previous.getExpiresAt()).isEqualTo(expiredAt);
    assertThat(previous.isExpired(now)).isTrue();

    var pendingInvitations =
        invitationRepository.findByTenantIdAndStatus(
            tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 10));

    assertThat(pendingInvitations.getTotalElements()).isEqualTo(2);
    assertThat(pendingInvitations.getContent())
        .extracting(Invitation::getId)
        .containsExactlyInAnyOrder(expiredInvitationId, saved.getId());

    assertThat(pendingInvitations.getContent())
        .filteredOn(invitation -> !invitation.isExpired(now))
        .extracting(Invitation::getId)
        .containsExactly(saved.getId());

    var summaries =
        invitationService.list(
            admin.getId(),
            tenant.getId(),
            branch.getId(),
            InvitationStatus.PENDING,
            PageRequest.of(0, 1));
    assertThat(summaries.getTotalElements()).isEqualTo(2L);
    assertThat(summaries.getContent())
        .containsExactly(
            new InvitationSummary(
                response.id(),
                email,
                InvitationStatus.PENDING,
                false,
                saved.getExpiresAt().toInstant(ZoneOffset.UTC)));

    var expiredPage =
        invitationService.list(
            admin.getId(),
            tenant.getId(),
            branch.getId(),
            InvitationStatus.PENDING,
            PageRequest.of(1, 1));
    assertThat(expiredPage.getContent())
        .containsExactly(
            new InvitationSummary(
                firstInvitation.id(),
                email,
                InvitationStatus.PENDING,
                true,
                expiredAt.toInstant(ZoneOffset.UTC)));
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void rollsBackCompanyReactivationWhenExistingBranchRoleConflicts() {
    String suffix = UUID.randomUUID().toString();
    Tenant tenant = tenantRepository.save(Tenant.create("A会社-" + suffix));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin-" + suffix + "@example.com");
    User invitee = createUser("invitee-" + suffix + "@example.com");
    try {
      createMembership(tenant, admin, TenantRole.HQ_ADMIN);
      TenantMembership membership = createMembership(tenant, invitee, TenantRole.MEMBER);
      BranchMembership managerAssignment =
          branchMembershipRepository.save(
              BranchMembership.assign(
                  tenant.getId(),
                  branch.getId(),
                  membership.getId(),
                  BranchRole.MANAGER,
                  JOINED_AT));
      membershipService.updateTenantMembership(
          admin.getId(), tenant.getId(), membership.getId(), null, MembershipStatus.INACTIVE);
      InvitationResponse issued =
          invitationService.issue(
              admin.getId(),
              tenant.getId(),
              invitee.getEmail(),
              TenantRole.MEMBER,
              branch.getId(),
              BranchRole.STAFF);
      String token = issued.inviteUrl().substring("/invite#token=".length());

      assertThatThrownBy(() -> invitationService.accept(invitee.getId(), token))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception ->
                  assertThat(exception.getErrorCode())
                      .isEqualTo(OrganizationErrorCode.MEMBERSHIP_CONFLICT));

      assertThat(tenantMembershipRepository.findById(membership.getId()).orElseThrow().getStatus())
          .isEqualTo(MembershipStatus.INACTIVE);
      BranchMembership assignment =
          branchMembershipRepository.findById(managerAssignment.getId()).orElseThrow();
      assertThat(assignment.getRole()).isEqualTo(BranchRole.MANAGER);
      assertThat(assignment.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
      assertThat(invitationRepository.findById(Long.valueOf(issued.id())).orElseThrow().getStatus())
          .isEqualTo(InvitationStatus.PENDING);
    } finally {
      jdbcTemplate.update("DELETE FROM invitations WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM branch_memberships WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM branches WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", admin.getId(), invitee.getId());
    }
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void onlyAcceptanceOrRevocationCanSucceedForSameInvitation() throws Exception {
    String suffix = UUID.randomUUID().toString();
    Tenant tenant = tenantRepository.save(Tenant.create("A会社-" + suffix));
    User admin = createUser("admin-" + suffix + "@example.com");
    User invitee = createUser("invitee-" + suffix + "@example.com");
    ExecutorService executor = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      createMembership(tenant, admin, TenantRole.HQ_ADMIN);
      InvitationResponse issued =
          invitationService.issue(
              admin.getId(), tenant.getId(), invitee.getEmail(), TenantRole.HQ_ADMIN, null, null);
      Long invitationId = Long.valueOf(issued.id());
      String token = issued.inviteUrl().substring("/invite#token=".length());
      Future<Boolean> accept =
          executor.submit(
              () -> {
                ready.countDown();
                start.await();
                try {
                  invitationService.accept(invitee.getId(), token);
                  return true;
                } catch (BusinessException exception) {
                  assertThat(exception.getErrorCode())
                      .isEqualTo(OrganizationErrorCode.INVITATION_INVALID);
                  return false;
                }
              });
      Future<Boolean> revoke =
          executor.submit(
              () -> {
                ready.countDown();
                start.await();
                try {
                  invitationService.revoke(admin.getId(), tenant.getId(), invitationId);
                  return true;
                } catch (BusinessException exception) {
                  assertThat(exception.getErrorCode())
                      .isEqualTo(OrganizationErrorCode.STATE_CONFLICT);
                  return false;
                }
              });
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();

      boolean accepted = accept.get(30, TimeUnit.SECONDS);
      assertThat(revoke.get(30, TimeUnit.SECONDS)).isEqualTo(!accepted);
      assertThat(invitationRepository.findById(invitationId).orElseThrow().getStatus())
          .isEqualTo(accepted ? InvitationStatus.ACCEPTED : InvitationStatus.REVOKED);
      assertThat(
              tenantMembershipRepository
                  .findByTenantIdAndUserId(tenant.getId(), invitee.getId())
                  .isPresent())
          .isEqualTo(accepted);
    } finally {
      start.countDown();
      executor.shutdownNow();
      if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Invitation tasks did not terminate");
      }
      jdbcTemplate.update("DELETE FROM invitations WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", admin.getId(), invitee.getId());
    }
  }

  @Test
  void deactivatesCompanyAndBranchMembershipsAndRejoinsThroughInvitation() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Tenant otherTenant = tenantRepository.save(Tenant.create("B会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch other = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    User invitee = createUser("invitee@example.com");
    TenantMembership membership = createMembership(tenant, invitee, TenantRole.MEMBER);
    TenantMembership otherMembership = createMembership(otherTenant, invitee, TenantRole.MEMBER);
    BranchMembership assignment =
        branchMembershipRepository.save(
            BranchMembership.assign(
                tenant.getId(), branch.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));
    BranchMembership otherAssignment =
        branchMembershipRepository.save(
            BranchMembership.assign(
                tenant.getId(), other.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));

    membershipService.updateTenantMembership(
        admin.getId(), tenant.getId(), membership.getId(), null, MembershipStatus.INACTIVE);
    entityManager.flush();
    entityManager.clear();
    assertThat(
            tenantMembershipRepository.findById(otherMembership.getId()).orElseThrow().getStatus())
        .isEqualTo(MembershipStatus.ACTIVE);
    assertThat(tenantMembershipRepository.findById(membership.getId()).orElseThrow().getEndedAt())
        .isNotNull();
    assertThat(
            branchMembershipRepository.findById(assignment.getId()).orElseThrow().getUnassignedAt())
        .isNotNull();
    assertThat(
            branchMembershipRepository.findById(otherAssignment.getId()).orElseThrow().getStatus())
        .isEqualTo(MembershipStatus.INACTIVE);

    InvitationResponse issued =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            invitee.getEmail(),
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);
    String token = issued.inviteUrl().substring("/invite#token=".length());
    var result = invitationService.accept(invitee.getId(), token);

    assertThat(reloadInvitation(issued).getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
    assertThat(result.membershipId()).isEqualTo(membership.getId().toString());
    TenantMembership rejoined =
        tenantMembershipRepository.findById(membership.getId()).orElseThrow();
    assertThat(rejoined.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(rejoined.getJoinedAt()).isEqualTo(JOINED_AT);
    assertThat(branchMembershipRepository.findById(assignment.getId()).orElseThrow().getStatus())
        .isEqualTo(MembershipStatus.ACTIVE);
    assertThat(
            branchMembershipRepository.findById(otherAssignment.getId()).orElseThrow().getStatus())
        .isEqualTo(MembershipStatus.INACTIVE);
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void concurrentSelfDemotionsLeaveOneActiveHqAdmin() throws Exception {
    String suffix = UUID.randomUUID().toString();
    Tenant tenant = tenantRepository.save(Tenant.create("A会社-" + suffix));
    User firstAdmin = createUser("first-" + suffix + "@example.com");
    User secondAdmin = createUser("second-" + suffix + "@example.com");
    ExecutorService executor = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      TenantMembership first = createMembership(tenant, firstAdmin, TenantRole.HQ_ADMIN);
      TenantMembership second = createMembership(tenant, secondAdmin, TenantRole.HQ_ADMIN);
      Future<Boolean> firstResult = executor.submit(() -> demoteConcurrently(first, ready, start));
      Future<Boolean> secondResult =
          executor.submit(() -> demoteConcurrently(second, ready, start));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();

      assertThat(
              List.of(
                  firstResult.get(30, TimeUnit.SECONDS), secondResult.get(30, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder(true, false);
      assertThat(
              tenantMembershipRepository.countByTenantIdAndStatusAndRole(
                  tenant.getId(), MembershipStatus.ACTIVE, TenantRole.HQ_ADMIN))
          .isEqualTo(1L);
    } finally {
      start.countDown();
      executor.shutdownNow();
      if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Membership tasks did not terminate");
      }
      jdbcTemplate.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenant.getId());
      jdbcTemplate.update(
          "DELETE FROM users WHERE id IN (?, ?)", firstAdmin.getId(), secondAdmin.getId());
    }
  }

  private boolean demoteConcurrently(
      TenantMembership member, CountDownLatch ready, CountDownLatch start)
      throws InterruptedException {
    ready.countDown();
    start.await();
    try {
      membershipService.updateTenantMembership(
          member.getUserId(), member.getTenantId(), member.getId(), TenantRole.MEMBER, null);
      return true;
    } catch (BusinessException exception) {
      assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.MEMBERSHIP_CONFLICT);
      return false;
    }
  }

  @Test
  void preventsRemovingLastActiveHqAdmin() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    User admin = createUser("admin@example.com");
    TenantMembership membership = createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    assertThatThrownBy(
            () ->
                membershipService.updateTenantMembership(
                    admin.getId(), tenant.getId(), membership.getId(), TenantRole.MEMBER, null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_CONFLICT));
    assertThat(membership.getRole()).isEqualTo(TenantRole.HQ_ADMIN);
    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
  }

  @Test
  void putsBranchMembershipIdempotentlyAndRejectsManagerPromotionByManager() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User manager = createUser("manager@example.com");
    TenantMembership managerMembership = createMembership(tenant, manager, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(),
            branch.getId(),
            managerMembership.getId(),
            BranchRole.MANAGER,
            JOINED_AT));
    User staff = createUser("staff@example.com");
    TenantMembership target = createMembership(tenant, staff, TenantRole.MEMBER);

    membershipService.putBranchMembership(
        manager.getId(),
        tenant.getId(),
        target.getId(),
        branch.getId(),
        BranchRole.STAFF,
        MembershipStatus.ACTIVE);
    entityManager.flush();
    entityManager.clear();
    BranchMembership original =
        branchMembershipRepository
            .findByTenantIdAndBranchIdAndTenantMembershipId(
                tenant.getId(), branch.getId(), target.getId())
            .orElseThrow();
    membershipService.putBranchMembership(
        manager.getId(),
        tenant.getId(),
        target.getId(),
        branch.getId(),
        BranchRole.STAFF,
        MembershipStatus.ACTIVE);
    entityManager.flush();
    entityManager.clear();
    assertThat(branchMembershipRepository.findById(original.getId()).orElseThrow().getAssignedAt())
        .isEqualTo(original.getAssignedAt());
    assertThatThrownBy(
            () ->
                membershipService.putBranchMembership(
                    manager.getId(),
                    tenant.getId(),
                    target.getId(),
                    branch.getId(),
                    BranchRole.MANAGER,
                    MembershipStatus.ACTIVE))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));
  }

  @Test
  void acceptsValidStaffInvitationAndCreatesBothMemberships() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    User invitee = createUser("invitee@example.com");
    InvitationResponse issued =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            invitee.getEmail(),
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);
    String token = issued.inviteUrl().substring("/invite#token=".length());
    entityManager.flush();
    entityManager.clear();

    InvitationAcceptanceResponse result = invitationService.accept(invitee.getId(), token);

    Invitation accepted = reloadInvitation(issued);
    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenant.getId(), invitee.getId())
            .orElseThrow();
    BranchMembership assignment =
        branchMembershipRepository
            .findByTenantIdAndBranchIdAndTenantMembershipId(
                tenant.getId(), branch.getId(), membership.getId())
            .orElseThrow();

    assertThat(membership.getRole()).isEqualTo(TenantRole.MEMBER);
    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(assignment.getRole()).isEqualTo(BranchRole.STAFF);
    assertThat(assignment.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
    assertThat(accepted.getAcceptedBy()).isEqualTo(invitee.getId());
    assertThat(accepted.getAcceptedAt()).isNotNull();
    assertThat(result)
        .isEqualTo(
            new InvitationAcceptanceResponse(
                tenant.getId().toString(),
                membership.getId().toString(),
                branch.getId().toString(),
                InvitationStatus.ACCEPTED));
  }

  @Test
  void revokesPendingHqAdminInvitationAndRejectsSecondRevocation() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    InvitationResponse issued =
        invitationService.issue(
            admin.getId(), tenant.getId(), "invitee@example.com", TenantRole.HQ_ADMIN, null, null);
    Long invitationId = Long.valueOf(issued.id());

    invitationService.revoke(admin.getId(), tenant.getId(), invitationId);

    assertThat(reloadInvitation(issued).getStatus()).isEqualTo(InvitationStatus.REVOKED);
    assertThatThrownBy(() -> invitationService.revoke(admin.getId(), tenant.getId(), invitationId))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.STATE_CONFLICT));
  }

  @Test
  void rejectsRevokingAnAcceptedInvitation() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    User invitee = createUser("invitee@example.com");
    InvitationResponse issued =
        invitationService.issue(
            admin.getId(), tenant.getId(), invitee.getEmail(), TenantRole.HQ_ADMIN, null, null);
    createMembership(tenant, invitee, TenantRole.HQ_ADMIN);
    Invitation accepted = reloadInvitation(issued);
    accepted.accept(invitee.getId(), accepted.getCreatedAt());
    entityManager.flush();
    entityManager.clear();

    assertThatThrownBy(
            () -> invitationService.revoke(admin.getId(), tenant.getId(), accepted.getId()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.STATE_CONFLICT));

    Invitation stored = reloadInvitation(issued);
    assertThat(stored.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
    assertThat(stored.getAcceptedBy()).isEqualTo(invitee.getId());
    assertThat(stored.getAcceptedAt()).isEqualTo(accepted.getCreatedAt());
  }

  @Test
  void managerCanRevokeManagedBranchInvitationButNotStaffBranchInvitation() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch managed = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch other = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    User manager = createUser("manager@example.com");
    TenantMembership membership = createMembership(tenant, manager, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), managed.getId(), membership.getId(), BranchRole.MANAGER, JOINED_AT));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), other.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));
    InvitationResponse managedInvitation =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "managed@example.com",
            TenantRole.MEMBER,
            managed.getId(),
            BranchRole.STAFF);
    InvitationResponse otherInvitation =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "other@example.com",
            TenantRole.MEMBER,
            other.getId(),
            BranchRole.STAFF);
    InvitationResponse hqInvitation =
        invitationService.issue(
            admin.getId(), tenant.getId(), "hq@example.com", TenantRole.HQ_ADMIN, null, null);

    invitationService.revoke(manager.getId(), tenant.getId(), Long.valueOf(managedInvitation.id()));

    assertThat(reloadInvitation(managedInvitation).getStatus()).isEqualTo(InvitationStatus.REVOKED);
    for (InvitationResponse forbidden : List.of(otherInvitation, hqInvitation)) {
      assertThatThrownBy(
              () ->
                  invitationService.revoke(
                      manager.getId(), tenant.getId(), Long.valueOf(forbidden.id())))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));
      assertThat(reloadInvitation(forbidden).getStatus()).isEqualTo(InvitationStatus.PENDING);
    }
  }

  @Test
  void rejectsRevokingInvitationFromAnotherTenant() {
    Tenant tenantA = tenantRepository.save(Tenant.create("A会社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B会社"));
    User admin = createUser("admin@example.com");
    createMembership(tenantA, admin, TenantRole.HQ_ADMIN);
    createMembership(tenantB, admin, TenantRole.HQ_ADMIN);
    InvitationResponse issued =
        invitationService.issue(
            admin.getId(), tenantB.getId(), "invitee@example.com", TenantRole.HQ_ADMIN, null, null);

    assertThatThrownBy(
            () ->
                invitationService.revoke(admin.getId(), tenantA.getId(), Long.valueOf(issued.id())))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));
    assertThat(reloadInvitation(issued).getStatus()).isEqualTo(InvitationStatus.PENDING);
  }

  @Test
  void doesNotExposeRawTokenOrHashInInvitationListJson() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    String email = "invitee@example.com";
    InvitationResponse issued =
        invitationService.issue(
            admin.getId(), tenant.getId(), email, TenantRole.HQ_ADMIN, null, null);
    String rawToken = issued.inviteUrl().substring("/invite#token=".length());
    String tokenHash = reloadInvitation(issued).getTokenHash();

    var page =
        invitationService.list(admin.getId(), tenant.getId(), null, null, PageRequest.of(0, 1));
    assertThat(page.getContent()).extracting(InvitationSummary::id).containsExactly(issued.id());

    JsonMapper mapper = JsonMapper.builder().build();
    String json = mapper.writeValueAsString(page.getContent());
    assertThat(mapper.readTree(json).get(0).get("email").asString()).isEqualTo(email);
    assertThat(json).doesNotContain(rawToken, tokenHash, "\"inviteUrl\"", "\"tokenHash\"");
  }

  @Test
  void listsOnlyManagedBranchInvitationsForManager() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch managed = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch other = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);
    User manager = createUser("manager@example.com");
    TenantMembership membership = createMembership(tenant, manager, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), managed.getId(), membership.getId(), BranchRole.MANAGER, JOINED_AT));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), other.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));

    invitationService.issue(
        admin.getId(),
        tenant.getId(),
        "other@example.com",
        TenantRole.MEMBER,
        other.getId(),
        BranchRole.STAFF);
    InvitationResponse expected =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "staff@example.com",
            TenantRole.MEMBER,
            managed.getId(),
            BranchRole.STAFF);

    var result =
        invitationService.list(manager.getId(), tenant.getId(), null, null, PageRequest.of(0, 1));
    assertThat(result.getTotalElements()).isEqualTo(1L);
    assertThat(result.getContent())
        .extracting(InvitationSummary::id)
        .containsExactly(expected.id());

    assertThatThrownBy(
            () ->
                invitationService.list(
                    manager.getId(), tenant.getId(), other.getId(), null, PageRequest.of(0, 1)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));
  }

  @Test
  void rejectsListingInvitationsAsStaff() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User staff = createUser("staff@example.com");
    TenantMembership membership = createMembership(tenant, staff, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), BranchRole.STAFF, JOINED_AT));

    assertThatThrownBy(
            () ->
                invitationService.list(
                    staff.getId(), tenant.getId(), null, null, PageRequest.of(0, 1)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));
  }

  @Test
  void rejectsListingInvitationsWithInactiveTenantMembership() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN).deactivate(JOINED_AT);

    assertThatThrownBy(
            () ->
                invitationService.list(
                    admin.getId(), tenant.getId(), null, null, PageRequest.of(0, 1)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  @Test
  void allowsHqAdminToInviteAnotherHqAdminWithoutBranch() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    InvitationResponse response =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "new-admin@example.com",
            TenantRole.HQ_ADMIN,
            null,
            null);

    Invitation saved = reloadInvitation(response);

    assertThat(saved.getTenantId()).isEqualTo(tenant.getId());
    assertThat(saved.getEmail()).isEqualTo("new-admin@example.com");
    assertThat(saved.getTenantRole()).isEqualTo(TenantRole.HQ_ADMIN);
    assertThat(saved.getBranchId()).isNull();
    assertThat(saved.getBranchRole()).isNull();
    assertThat(saved.getInvitedBy()).isEqualTo(admin.getId());
    assertThat(saved.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(response.status()).isEqualTo(InvitationStatus.PENDING);
  }

  @Test
  void allowsHqAdminToInviteManagerToBranch() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    InvitationResponse response =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "new-manager@example.com",
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.MANAGER);

    Invitation saved = reloadInvitation(response);

    assertThat(saved.getTenantId()).isEqualTo(tenant.getId());
    assertThat(saved.getEmail()).isEqualTo("new-manager@example.com");
    assertThat(saved.getTenantRole()).isEqualTo(TenantRole.MEMBER);
    assertThat(saved.getBranchId()).isEqualTo(branch.getId());
    assertThat(saved.getBranchRole()).isEqualTo(BranchRole.MANAGER);
    assertThat(saved.getInvitedBy()).isEqualTo(admin.getId());
    assertThat(saved.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(response.status()).isEqualTo(InvitationStatus.PENDING);
  }

  @Test
  void rejectsManagerInvitingHqAdmin() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User manager = createUser("manager@example.com");
    TenantMembership membership = createMembership(tenant, manager, TenantRole.MEMBER);
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), BranchRole.MANAGER, JOINED_AT));

    entityManager.flush();
    entityManager.clear();

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    manager.getId(),
                    tenant.getId(),
                    "new-admin@example.com",
                    TenantRole.HQ_ADMIN,
                    null,
                    null))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.FORBIDDEN));

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsHqAdminInvitationWithBranchInformation() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenant.getId(),
                    "new-admin@example.com",
                    TenantRole.HQ_ADMIN,
                    branch.getId(),
                    BranchRole.MANAGER))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("HQ admin invitations cannot specify a branch or branch role");

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsMemberInvitationWithoutBranchId() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenant.getId(),
                    "staff@example.com",
                    TenantRole.MEMBER,
                    null,
                    BranchRole.STAFF))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Member invitations require a branch and a branch role");

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsMemberInvitationWithoutBranchRole() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenant.getId(),
                    "staff@example.com",
                    TenantRole.MEMBER,
                    branch.getId(),
                    null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Member invitations require a branch and a branch role");

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsHqAdminInvitingStaffToBranchInAnotherTenant() {
    Tenant tenantA = tenantRepository.save(Tenant.create("A会社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B会社"));
    Branch branchB = branchRepository.save(Branch.create(tenantB.getId(), "新宿店", null));

    User admin = createUser("admin@example.com");
    createMembership(tenantA, admin, TenantRole.HQ_ADMIN);

    entityManager.flush();
    entityManager.clear();

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenantA.getId(),
                    "staff@example.com",
                    TenantRole.MEMBER,
                    branchB.getId(),
                    BranchRole.STAFF))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenantA.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenantB.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsHqAdminInvitingStaffToInactiveBranch() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    entityManager.flush();

    int updatedRows =
        entityManager
            .createNativeQuery("UPDATE branches SET status = 'INACTIVE' WHERE id = :id")
            .setParameter("id", branch.getId())
            .executeUpdate();

    assertThat(updatedRows).isEqualTo(1);

    entityManager.clear();

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenant.getId(),
                    "staff@example.com",
                    TenantRole.MEMBER,
                    branch.getId(),
                    BranchRole.STAFF))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void allowsInvitationsForSameEmailInDifferentTenants() {
    Tenant tenantA = tenantRepository.save(Tenant.create("A会社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B会社"));

    Branch branchA = branchRepository.save(Branch.create(tenantA.getId(), "新宿店", null));
    Branch branchB = branchRepository.save(Branch.create(tenantB.getId(), "渋谷店", null));

    User adminA = createUser("admin-a@example.com");
    User adminB = createUser("admin-b@example.com");

    createMembership(tenantA, adminA, TenantRole.HQ_ADMIN);
    createMembership(tenantB, adminB, TenantRole.HQ_ADMIN);

    String email = "staff@example.com";

    InvitationResponse responseA =
        invitationService.issue(
            adminA.getId(),
            tenantA.getId(),
            email,
            TenantRole.MEMBER,
            branchA.getId(),
            BranchRole.STAFF);

    Invitation invitationA = reloadInvitation(responseA);

    InvitationResponse responseB =
        invitationService.issue(
            adminB.getId(),
            tenantB.getId(),
            email,
            TenantRole.MEMBER,
            branchB.getId(),
            BranchRole.STAFF);

    Invitation invitationB = reloadInvitation(responseB);

    assertThat(invitationA.getId()).isNotEqualTo(invitationB.getId());
    assertThat(invitationA.getEmail()).isEqualTo(email);
    assertThat(invitationB.getEmail()).isEqualTo(email);

    assertThat(invitationA.getTenantId()).isEqualTo(tenantA.getId());
    assertThat(invitationB.getTenantId()).isEqualTo(tenantB.getId());

    assertThat(invitationA.getBranchId()).isEqualTo(branchA.getId());
    assertThat(invitationB.getBranchId()).isEqualTo(branchB.getId());

    assertThat(invitationA.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(invitationB.getStatus()).isEqualTo(InvitationStatus.PENDING);

    assertThat(invitationA.getTokenHash()).isNotEqualTo(invitationB.getTokenHash());

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenantA.getId(), InvitationStatus.PENDING, PageRequest.of(0, 10))
                .getTotalElements())
        .isEqualTo(1);

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenantB.getId(), InvitationStatus.PENDING, PageRequest.of(0, 10))
                .getTotalElements())
        .isEqualTo(1);
  }

  @Test
  void rejectsDuplicateInvitationAfterEmailNormalization() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    InvitationResponse firstResponse =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "staff@example.com",
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);

    Invitation firstInvitation = reloadInvitation(firstResponse);

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenant.getId(),
                    "  STAFF@Example.com  ",
                    TenantRole.MEMBER,
                    branch.getId(),
                    BranchRole.STAFF))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.INVITATION_CONFLICT));

    entityManager.flush();
    entityManager.clear();

    var pendingInvitations =
        invitationRepository.findByTenantIdAndStatus(
            tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 10));

    assertThat(pendingInvitations.getTotalElements()).isEqualTo(1);
    assertThat(pendingInvitations.getContent())
        .extracting(Invitation::getId)
        .containsExactly(firstInvitation.getId());
    assertThat(pendingInvitations.getContent())
        .extracting(Invitation::getEmail)
        .containsExactly("staff@example.com");
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   ", "スタッフ@example.com"})
  void rejectsInvalidInvitationEmail(String email) {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenant.getId(),
                    email,
                    TenantRole.MEMBER,
                    branch.getId(),
                    BranchRole.STAFF))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void rejectsInvitationEmailLongerThan254Characters() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    String email = "a".repeat(243) + "@example.com";

    assertThat(email).hasSize(255);

    assertThatThrownBy(
            () ->
                invitationService.issue(
                    admin.getId(),
                    tenant.getId(),
                    email,
                    TenantRole.MEMBER,
                    branch.getId(),
                    BranchRole.STAFF))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(
            invitationRepository
                .findByTenantIdAndStatus(
                    tenant.getId(), InvitationStatus.PENDING, PageRequest.of(0, 1))
                .getTotalElements())
        .isZero();
  }

  @Test
  void setsInvitationExpirationTo24HoursAfterIssuance() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    Instant beforeIssue = Instant.now();

    InvitationResponse response =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "staff@example.com",
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);

    Instant afterIssue = Instant.now();

    assertThat(response.expiresAt())
        .isBetween(beforeIssue.plus(24, ChronoUnit.HOURS), afterIssue.plus(24, ChronoUnit.HOURS));

    Invitation invitation = reloadInvitation(response);

    assertThat(invitation.getExpiresAt().toInstant(ZoneOffset.UTC))
        .isCloseTo(response.expiresAt(), within(1, ChronoUnit.SECONDS));
  }

  @Test
  void doesNotExposeRawTokenInInvitationResponseToString() {
    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    User admin = createUser("admin@example.com");
    createMembership(tenant, admin, TenantRole.HQ_ADMIN);

    InvitationResponse response =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "staff@example.com",
            TenantRole.MEMBER,
            branch.getId(),
            BranchRole.STAFF);

    String rawToken = response.inviteUrl().substring("/invite#token=".length());

    Invitation invitation = reloadInvitation(response);

    assertThat(response.toString())
        .contains(response.id())
        .contains(InvitationStatus.PENDING.name())
        .contains(response.expiresAt().toString())
        .doesNotContain(rawToken)
        .doesNotContain(response.inviteUrl())
        .doesNotContain(invitation.getTokenHash());
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void allowsOnlyOneConcurrentInvitationForSameTenantAndEmail() throws Exception {
    String suffix = UUID.randomUUID().toString();

    Tenant tenant = tenantRepository.save(Tenant.create("A会社-" + suffix));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));

    User adminA = createUser("admin-a-" + suffix + "@example.com");
    User adminB = createUser("admin-b-" + suffix + "@example.com");

    createMembership(tenant, adminA, TenantRole.HQ_ADMIN);
    createMembership(tenant, adminB, TenantRole.HQ_ADMIN);

    String email = "staff-" + suffix + "@example.com";

    ExecutorService executor = Executors.newFixedThreadPool(2);
    CountDownLatch readyLatch = new CountDownLatch(2);
    CountDownLatch startLatch = new CountDownLatch(1);

    try {
      Future<Boolean> first =
          executor.submit(
              () ->
                  issueInvitationConcurrently(
                      adminA.getId(),
                      tenant.getId(),
                      branch.getId(),
                      email,
                      readyLatch,
                      startLatch));

      Future<Boolean> second =
          executor.submit(
              () ->
                  issueInvitationConcurrently(
                      adminB.getId(),
                      tenant.getId(),
                      branch.getId(),
                      email,
                      readyLatch,
                      startLatch));

      assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();

      startLatch.countDown();

      assertThat(new Boolean[] {first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)})
          .containsExactlyInAnyOrder(true, false);

      Long invitationCount =
          jdbcTemplate.queryForObject(
              """
              SELECT COUNT(*)
              FROM invitations
              WHERE tenant_id = ?
                AND email = ?
                AND status = 'PENDING'
              """,
              Long.class,
              tenant.getId(),
              email);

      assertThat(invitationCount).isEqualTo(1L);
    } finally {
      startLatch.countDown();
      executor.shutdownNow();

      if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Concurrent invitation tasks did not terminate");
      }

      jdbcTemplate.update("DELETE FROM invitations WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM branch_memberships WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM branches WHERE tenant_id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenant.getId());
      jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", adminA.getId(), adminB.getId());
    }
  }

  private boolean issueInvitationConcurrently(
      Long userId,
      Long tenantId,
      Long branchId,
      String email,
      CountDownLatch readyLatch,
      CountDownLatch startLatch)
      throws InterruptedException {
    readyLatch.countDown();

    if (!startLatch.await(10, TimeUnit.SECONDS)) {
      throw new IllegalStateException("Timed out waiting to start invitation issuance");
    }

    try {
      invitationService.issue(
          userId, tenantId, email, TenantRole.MEMBER, branchId, BranchRole.STAFF);

      return true;
    } catch (BusinessException exception) {
      assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.INVITATION_CONFLICT);

      return false;
    }
  }

  private User createUser(String email) {
    return userRepository.save(User.createVerified(email, "Test User", JOINED_AT));
  }

  private TenantMembership createMembership(Tenant tenant, User user, TenantRole role) {
    return tenantMembershipRepository.save(
        TenantMembership.join(tenant.getId(), user.getId(), role, JOINED_AT));
  }

  private Invitation reloadInvitation(InvitationResponse response) {
    entityManager.flush();
    entityManager.clear();
    return invitationRepository.findById(Long.valueOf(response.id())).orElseThrow();
  }
}
