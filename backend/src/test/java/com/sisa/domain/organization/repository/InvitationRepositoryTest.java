package com.sisa.domain.organization.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.Invitation;
import com.sisa.domain.organization.entity.InvitationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
public class InvitationRepositoryTest {
  @Autowired TenantRepository tenantRepository;
  @Autowired BranchRepository branchRepository;
  @Autowired BranchMembershipRepository branchMembershipRepository;
  @Autowired UserRepository userRepository;
  @Autowired TenantMembershipRepository tenantMembershipRepository;
  @Autowired InvitationRepository invitationRepository;
  @Autowired EntityManager entityManager;

  @Test
  public void savesAndFindsInvitationByTokenHashForUpdate() {

    Tenant tenant = createTenant("A会社");
    User inviter = createUser("abc@abc.com");

    createMembership(tenant, inviter);

    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    String tokenHash = "a".repeat(64);

    Invitation saved =
        createInvitation(tenant, inviter, "invitee@example.com", tokenHash, now.plusHours(1));
    Long invitationId = saved.getId();

    entityManager.flush();
    entityManager.clear();

    Invitation found = invitationRepository.findByTokenHashForUpdate(tokenHash).orElseThrow();

    assertThat(found.getId()).isEqualTo(invitationId);
    assertThat(found.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(found.getInvitedBy()).isEqualTo(inviter.getId());
    assertThat(found.getAcceptedBy()).isNull();
    assertThat(found.getCreatedAt()).isNotNull();
    assertThat(found.getUpdatedAt()).isAfterOrEqualTo(found.getCreatedAt());
  }

  @Test
  public void findsInvitationForUpdateOnlyWithinItsTenant() {
    Tenant tenantA = createTenant("a");
    Tenant tenantB = createTenant("b");
    User inviter = createUser("abc@abc.com");
    createMembership(tenantA, inviter);

    String tokenHash = "a".repeat(64);
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

    Invitation saved =
        createInvitation(tenantA, inviter, "invitee@example.com", tokenHash, now.plusHours(1));
    Long invitationId = saved.getId();

    Invitation found =
        invitationRepository
            .findByTenantIdAndIdForUpdate(tenantA.getId(), invitationId)
            .orElseThrow();

    assertThat(found.getId()).isEqualTo(invitationId);

    assertThat(invitationRepository.findByTenantIdAndIdForUpdate(tenantB.getId(), invitationId))
        .isEmpty();
  }

  @Test
  public void detectsPendingInvitationOnlyBeforeExpiration() {
    Tenant tenantA = createTenant("a");
    User inviter = createUser("abc@abc.com");
    createMembership(tenantA, inviter);

    String tokenHash = "a".repeat(64);
    LocalDateTime expiresAt = LocalDateTime.now(ZoneOffset.UTC).plusHours(1).withNano(0);

    createInvitation(tenantA, inviter, "invitee@example.com", tokenHash, expiresAt);

    entityManager.flush();
    entityManager.clear();

    assertThat(
            invitationRepository.existsByTenantIdAndEmailAndStatusAndExpiresAtAfter(
                tenantA.getId(),
                "invitee@example.com",
                InvitationStatus.PENDING,
                expiresAt.minusSeconds(1)))
        .isTrue();

    assertThat(
            invitationRepository.existsByTenantIdAndEmailAndStatusAndExpiresAtAfter(
                tenantA.getId(), "invitee@example.com", InvitationStatus.PENDING, expiresAt))
        .isFalse();
  }

  @Test
  void listsInvitationsOnlyWithinTenantAndStatus() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).withNano(0);
    LocalDateTime expiresAt = now.plusHours(1);
    User inviter = createUser("inviter@example.com");
    Long tenantAId = tenantA.getId();

    createMembership(tenantA, inviter);
    createMembership(tenantB, inviter);

    Invitation pendingInA =
        createInvitation(tenantA, inviter, "pending-a@example.com", "a".repeat(64), expiresAt);
    Invitation revokedInA =
        createInvitation(tenantA, inviter, "revoked-a@example.com", "b".repeat(64), expiresAt);
    revokedInA.revoke();
    createInvitation(tenantB, inviter, "pending-b@example.com", "c".repeat(64), expiresAt);

    Long expectedId = pendingInA.getId();
    entityManager.flush();
    entityManager.clear();

    Page<Invitation> result =
        invitationRepository.findByTenantIdAndStatus(
            tenantAId, InvitationStatus.PENDING, PageRequest.of(0, 1));

    assertThat(result.getContent()).extracting(Invitation::getId).containsExactly(expectedId);
    assertThat(result.getTotalElements()).isEqualTo(1L);
  }

  @Test
  void findsHqAdminInvitationsOnlyWithinTenant() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");
    User inviter = createUser("inviter@example.com");
    createMembership(tenantA, inviter);
    createMembership(tenantB, inviter);
    LocalDateTime expiresAt = LocalDateTime.now(ZoneOffset.UTC).plusHours(1);

    createInvitation(tenantB, inviter, "invitee-b@example.com", "a".repeat(64), expiresAt);
    Invitation firstInA =
        createInvitation(tenantA, inviter, "pending-a@example.com", "b".repeat(64), expiresAt);
    Invitation secondInA =
        createInvitation(tenantA, inviter, "revoked-a@example.com", "c".repeat(64), expiresAt);
    secondInA.revoke();
    entityManager.flush();
    entityManager.clear();

    Page<Invitation> result =
        invitationRepository.findInvitationsForHqAdmin(
            tenantA.getId(), null, null, PageRequest.of(0, 1, Sort.by("id")));

    assertThat(result.getContent()).extracting(Invitation::getId).containsExactly(firstInA.getId());
    assertThat(result.getTotalElements()).isEqualTo(2L);
  }

  @Test
  void filtersHqAdminInvitationPageByBranchAndStatus() {
    Tenant tenant = createTenant("A会社");
    Branch targetBranch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch otherBranch = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    User inviter = createUser("inviter@example.com");
    createMembership(tenant, inviter);
    LocalDateTime expiresAt = LocalDateTime.now(ZoneOffset.UTC).plusHours(1);

    createStaffInvitation(otherBranch, inviter, "other@example.com", "a".repeat(64), expiresAt);
    Invitation revoked =
        createStaffInvitation(
            targetBranch, inviter, "revoked@example.com", "b".repeat(64), expiresAt);
    revoked.revoke();
    Invitation firstPending =
        createStaffInvitation(
            targetBranch, inviter, "first@example.com", "c".repeat(64), expiresAt);
    createStaffInvitation(targetBranch, inviter, "second@example.com", "d".repeat(64), expiresAt);
    entityManager.flush();
    entityManager.clear();

    Page<Invitation> result =
        invitationRepository.findInvitationsForHqAdmin(
            tenant.getId(),
            targetBranch.getId(),
            InvitationStatus.PENDING,
            PageRequest.of(0, 1, Sort.by("id")));

    assertThat(result.getContent())
        .extracting(Invitation::getId)
        .containsExactly(firstPending.getId());
    assertThat(result.getTotalElements()).isEqualTo(2L);
  }

  @Test
  void findsManagerInvitationsOnlyInManagedBranch() {
    Tenant tenant = createTenant("A会社");
    Branch managedBranch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch otherBranch = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    User inviter = createUser("inviter@example.com");
    createMembership(tenant, inviter);
    User manager = createUser("manager@example.com");
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    TenantMembership managerMembership =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), manager.getId(), TenantRole.MEMBER, now));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(),
            managedBranch.getId(),
            managerMembership.getId(),
            BranchRole.MANAGER,
            now));

    LocalDateTime expiresAt = now.plusHours(1);
    createStaffInvitation(otherBranch, inviter, "other@example.com", "a".repeat(64), expiresAt);
    Invitation firstInManagedBranch =
        createStaffInvitation(
            managedBranch, inviter, "first@example.com", "b".repeat(64), expiresAt);
    createStaffInvitation(managedBranch, inviter, "second@example.com", "c".repeat(64), expiresAt);
    entityManager.flush();
    entityManager.clear();

    Page<Invitation> result =
        invitationRepository.findInvitationsForManager(
            tenant.getId(),
            managerMembership.getId(),
            null,
            null,
            PageRequest.of(0, 1, Sort.by("id")));

    assertThat(result.getContent())
        .extracting(Invitation::getId)
        .containsExactly(firstInManagedBranch.getId());
    assertThat(result.getTotalElements()).isEqualTo(2L);
  }

  @Test
  void excludesInvitationsInBranchWhereManagerIsAssignedAsStaff() {
    Tenant tenant = createTenant("A会社");
    Branch managedBranch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch staffBranch = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    User inviter = createUser("inviter@example.com");
    createMembership(tenant, inviter);
    User manager = createUser("manager@example.com");
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    TenantMembership membership =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), manager.getId(), TenantRole.MEMBER, now));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), managedBranch.getId(), membership.getId(), BranchRole.MANAGER, now));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), staffBranch.getId(), membership.getId(), BranchRole.STAFF, now));

    LocalDateTime expiresAt = now.plusHours(1);
    createStaffInvitation(
        staffBranch, inviter, "staff-branch@example.com", "a".repeat(64), expiresAt);
    Invitation firstInManagedBranch =
        createStaffInvitation(
            managedBranch, inviter, "first@example.com", "b".repeat(64), expiresAt);
    createStaffInvitation(managedBranch, inviter, "second@example.com", "c".repeat(64), expiresAt);
    entityManager.flush();
    entityManager.clear();

    Page<Invitation> result =
        invitationRepository.findInvitationsForManager(
            tenant.getId(), membership.getId(), null, null, PageRequest.of(0, 1, Sort.by("id")));

    assertThat(result.getContent())
        .extracting(Invitation::getId)
        .containsExactly(firstInManagedBranch.getId());
    assertThat(result.getTotalElements()).isEqualTo(2L);
  }

  @Test
  void excludesManagerInvitationsWhenBranchOrAssignmentIsInactive() {
    Tenant tenant = createTenant("A会社");
    Branch managedBranch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch inactiveBranch = branchRepository.save(Branch.create(tenant.getId(), "渋谷店", null));
    Branch unassignedBranch = branchRepository.save(Branch.create(tenant.getId(), "池袋店", null));
    User inviter = createUser("inviter@example.com");
    createMembership(tenant, inviter);
    User manager = createUser("manager@example.com");
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    TenantMembership membership =
        tenantMembershipRepository.save(
            TenantMembership.join(tenant.getId(), manager.getId(), TenantRole.MEMBER, now));

    for (Branch branch : new Branch[] {managedBranch, inactiveBranch, unassignedBranch}) {
      BranchMembership assignment =
          branchMembershipRepository.save(
              BranchMembership.assign(
                  tenant.getId(), branch.getId(), membership.getId(), BranchRole.MANAGER, now));
      if (branch == unassignedBranch) {
        assignment.unassign(now);
      }
    }

    LocalDateTime expiresAt = now.plusHours(1);
    createStaffInvitation(
        inactiveBranch, inviter, "inactive@example.com", "a".repeat(64), expiresAt);
    createStaffInvitation(
        unassignedBranch, inviter, "unassigned@example.com", "b".repeat(64), expiresAt);
    Invitation firstInManagedBranch =
        createStaffInvitation(
            managedBranch, inviter, "first@example.com", "c".repeat(64), expiresAt);
    createStaffInvitation(managedBranch, inviter, "second@example.com", "d".repeat(64), expiresAt);
    entityManager.flush();
    entityManager
        .createNativeQuery("UPDATE branches SET status = 'INACTIVE' WHERE id = :id")
        .setParameter("id", inactiveBranch.getId())
        .executeUpdate();
    entityManager.clear();

    Page<Invitation> result =
        invitationRepository.findInvitationsForManager(
            tenant.getId(), membership.getId(), null, null, PageRequest.of(0, 1, Sort.by("id")));

    assertThat(result.getContent())
        .extracting(Invitation::getId)
        .containsExactly(firstInManagedBranch.getId());
    assertThat(result.getTotalElements()).isEqualTo(2L);
  }

  @Test
  void excludesOtherTenantAndHqAdminInvitationsFromManagerPage() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");
    Branch branchA = branchRepository.save(Branch.create(tenantA.getId(), "新宿店", null));
    Branch branchB = branchRepository.save(Branch.create(tenantB.getId(), "渋谷店", null));
    User inviter = createUser("inviter@example.com");
    createMembership(tenantA, inviter);
    createMembership(tenantB, inviter);
    User manager = createUser("manager@example.com");
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    TenantMembership membershipA =
        tenantMembershipRepository.save(
            TenantMembership.join(tenantA.getId(), manager.getId(), TenantRole.MEMBER, now));
    TenantMembership membershipB =
        tenantMembershipRepository.save(
            TenantMembership.join(tenantB.getId(), manager.getId(), TenantRole.MEMBER, now));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenantA.getId(), branchA.getId(), membershipA.getId(), BranchRole.MANAGER, now));
    branchMembershipRepository.save(
        BranchMembership.assign(
            tenantB.getId(), branchB.getId(), membershipB.getId(), BranchRole.MANAGER, now));

    LocalDateTime expiresAt = now.plusHours(1);
    createStaffInvitation(branchB, inviter, "other@example.com", "a".repeat(64), expiresAt);
    createInvitation(tenantA, inviter, "hq-admin@example.com", "b".repeat(64), expiresAt);
    Invitation firstInA =
        createStaffInvitation(branchA, inviter, "first@example.com", "c".repeat(64), expiresAt);
    createStaffInvitation(branchA, inviter, "second@example.com", "d".repeat(64), expiresAt);
    entityManager.flush();
    entityManager.clear();

    Page<Invitation> result =
        invitationRepository.findInvitationsForManager(
            tenantA.getId(), membershipA.getId(), null, null, PageRequest.of(0, 1, Sort.by("id")));

    assertThat(result.getContent()).extracting(Invitation::getId).containsExactly(firstInA.getId());
    assertThat(result.getTotalElements()).isEqualTo(2L);
  }

  @Test
  void persistsAcceptedInvitation() {
    Tenant tenant = createTenant("A会社");
    User inviter = createUser("inviter@example.com");
    User invitee = createUser("invitee@example.com");
    createMembership(tenant, inviter);
    createMembership(tenant, invitee);
    String tokenHash = "a".repeat(64);
    LocalDateTime expiresAt = LocalDateTime.now(ZoneOffset.UTC).withNano(0).plusHours(1);
    Invitation saved =
        createInvitation(tenant, inviter, "invitee@example.com", tokenHash, expiresAt);
    Long invitationId = saved.getId();

    entityManager.flush();
    entityManager.clear();

    Invitation pending = invitationRepository.findByTokenHashForUpdate(tokenHash).orElseThrow();
    LocalDateTime previousUpdatedAt = pending.getUpdatedAt();
    LocalDateTime acceptedAt = expiresAt.minusSeconds(1);
    pending.accept(invitee.getId(), acceptedAt);

    entityManager.flush();
    entityManager.clear();

    Invitation accepted =
        invitationRepository
            .findByTenantIdAndIdForUpdate(tenant.getId(), invitationId)
            .orElseThrow();
    assertThat(accepted.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
    assertThat(accepted.getAcceptedBy()).isEqualTo(invitee.getId());
    assertThat(accepted.getAcceptedAt()).isEqualTo(acceptedAt);
    assertThat(accepted.getUpdatedAt()).isAfter(previousUpdatedAt);
  }

  private Tenant createTenant(String name) {
    return tenantRepository.save(Tenant.create(name));
  }

  private User createUser(String email) {
    return userRepository.save(
        User.createVerified(email, "社員", LocalDateTime.of(2026, 12, 13, 10, 0)));
  }

  private TenantMembership createMembership(Tenant tenant, User user) {
    return tenantMembershipRepository.save(
        TenantMembership.join(
            tenant.getId(),
            user.getId(),
            TenantRole.HQ_ADMIN,
            LocalDateTime.of(2026, 12, 13, 10, 0)));
  }

  private Invitation createInvitation(
      Tenant tenant, User inviter, String email, String tokenHash, LocalDateTime expiresAt) {
    return invitationRepository.save(
        Invitation.issue(
            tenant.getId(),
            null,
            email,
            TenantRole.HQ_ADMIN,
            null,
            tokenHash,
            inviter.getId(),
            expiresAt));
  }

  private Invitation createStaffInvitation(
      Branch branch, User inviter, String email, String tokenHash, LocalDateTime expiresAt) {
    return invitationRepository.save(
        Invitation.issue(
            branch.getTenantId(),
            branch.getId(),
            email,
            TenantRole.MEMBER,
            BranchRole.STAFF,
            tokenHash,
            inviter.getId(),
            expiresAt));
  }
}
