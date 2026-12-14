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

    Tenant tenant = tenantRepository.save(Tenant.create("A会社"));
    LocalDateTime verifiedAt = LocalDateTime.of(2026, 12, 13, 10, 0);
    User inviter = userRepository.save(User.createVerified("abc@abc.com", "inviter", verifiedAt));

    tenantMembershipRepository.save(
        TenantMembership.join(tenant.getId(), inviter.getId(), TenantRole.HQ_ADMIN, verifiedAt));

    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    String tokenHash = "a".repeat(64);

    Invitation saved =
        invitationRepository.save(
            Invitation.issue(
                tenant.getId(),
                null,
                "invitee@example.com",
                TenantRole.HQ_ADMIN,
                null,
                tokenHash,
                inviter.getId(),
                now.plusHours(1)));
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
    Tenant tenantA = tenantRepository.save(Tenant.create("a"));
    Tenant tenantB = tenantRepository.save(Tenant.create("b"));
    LocalDateTime verifiedAt = LocalDateTime.of(2026, 12, 13, 10, 0);
    User inviter = userRepository.save(User.createVerified("abc@abc.com", "inviter", verifiedAt));
    tenantMembershipRepository.save(
        TenantMembership.join(tenantA.getId(), inviter.getId(), TenantRole.HQ_ADMIN, verifiedAt));

    String tokenHash = "a".repeat(64);
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

    Invitation saved =
        invitationRepository.save(
            Invitation.issue(
                tenantA.getId(),
                null,
                "invitee@example.com",
                TenantRole.HQ_ADMIN,
                null,
                tokenHash,
                inviter.getId(),
                now.plusHours(1)));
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
    Tenant tenantA = tenantRepository.save(Tenant.create("a"));
    LocalDateTime verifiedAt = LocalDateTime.of(2026, 12, 13, 10, 0);
    User inviter = userRepository.save(User.createVerified("abc@abc.com", "inviter", verifiedAt));
    tenantMembershipRepository.save(
        TenantMembership.join(tenantA.getId(), inviter.getId(), TenantRole.HQ_ADMIN, verifiedAt));

    String tokenHash = "a".repeat(64);
    LocalDateTime expiresAt = LocalDateTime.now(ZoneOffset.UTC).plusHours(1).withNano(0);

    invitationRepository.save(
        Invitation.issue(
            tenantA.getId(),
            null,
            "invitee@example.com",
            TenantRole.HQ_ADMIN,
            null,
            tokenHash,
            inviter.getId(),
            expiresAt));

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
    Tenant tenantA = tenantRepository.save(Tenant.create("A会社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B会社"));
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).withNano(0);
    LocalDateTime expiresAt = now.plusHours(1);
    User inviter = userRepository.save(User.createVerified("inviter@example.com", "inviter", now));
    Long inviterId = inviter.getId();
    Long tenantAId = tenantA.getId();
    Long tenantBId = tenantB.getId();

    tenantMembershipRepository.save(
        TenantMembership.join(tenantAId, inviterId, TenantRole.HQ_ADMIN, now));
    tenantMembershipRepository.save(
        TenantMembership.join(tenantBId, inviterId, TenantRole.HQ_ADMIN, now));

    Invitation pendingInA =
        invitationRepository.save(
            Invitation.issue(
                tenantAId,
                null,
                "pending-a@example.com",
                TenantRole.HQ_ADMIN,
                null,
                "a".repeat(64),
                inviterId,
                expiresAt));
    Invitation revokedInA =
        invitationRepository.save(
            Invitation.issue(
                tenantAId,
                null,
                "revoked-a@example.com",
                TenantRole.HQ_ADMIN,
                null,
                "b".repeat(64),
                inviterId,
                expiresAt));
    revokedInA.revoke();
    invitationRepository.save(
        Invitation.issue(
            tenantBId,
            null,
            "pending-b@example.com",
            TenantRole.HQ_ADMIN,
            null,
            "c".repeat(64),
            inviterId,
            expiresAt));

    Long expectedId = pendingInA.getId();
    entityManager.flush();
    entityManager.clear();

    Page<Invitation> result =
        invitationRepository.findByTenantIdAndStatus(
            tenantAId, InvitationStatus.PENDING, PageRequest.of(0, 1));

    assertThat(result.getContent()).extracting(Invitation::getId).containsExactly(expectedId);
    assertThat(result.getTotalElements()).isEqualTo(1L);
  }
}
