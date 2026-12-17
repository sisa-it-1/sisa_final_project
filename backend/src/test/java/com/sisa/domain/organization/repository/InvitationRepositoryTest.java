package com.sisa.domain.organization.repository;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
public class InvitationRepositoryTest {
  @Autowired TenantRepository tenantRepository;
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
}
