package com.sisa.domain.organization.service;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.dto.response.InvitationResponse;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.Invitation;
import com.sisa.domain.organization.entity.InvitationStatus;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.InvitationRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.global.error.BusinessException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class InvitationService {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int TOKEN_BYTES = 32;
  private static final int INVITATION_TTL_HOURS = 24;
  private static final int MAX_EMAIL_LENGTH = 254;

  private final MembershipAccess membershipAccess;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final TenantRepository tenantRepository;
  private final InvitationRepository invitationRepository;

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public InvitationResponse issue(
      Long userId,
      Long tenantId,
      String email,
      TenantRole tenantRole,
      Long branchId,
      BranchRole branchRole) {
    membershipAccess.requireTenant(userId, tenantId);

    tenantRepository
        .findForUpdate(tenantId)
        .filter(tenant -> tenant.getStatus() == OrganizationStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.NOT_FOUND));

    requireIssuePermission(userId, tenantId, tenantRole, branchId, branchRole);

    String normalizedEmail = normalizeAndValidateEmail(email);
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

    if (invitationRepository.existsByTenantIdAndEmailAndStatusAndExpiresAtAfter(
        tenantId, normalizedEmail, InvitationStatus.PENDING, now)) {
      throw new BusinessException(OrganizationErrorCode.INVITATION_CONFLICT);
    }

    byte[] randomBytes = new byte[TOKEN_BYTES];
    RANDOM.nextBytes(randomBytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);

    Invitation invitation =
        Invitation.issue(
            tenantId,
            branchId,
            normalizedEmail,
            tenantRole,
            branchRole,
            hashToken(token),
            userId,
            now.plusHours(INVITATION_TTL_HOURS));

    Invitation saved = invitationRepository.save(invitation);

    return new InvitationResponse(
        saved.getId().toString(),
        saved.getStatus(),
        saved.getExpiresAt().toInstant(ZoneOffset.UTC),
        "/invite#token=" + token);
  }

  private void requireIssuePermission(
      Long userId, Long tenantId, TenantRole tenantRole, Long branchId, BranchRole branchRole) {
    TenantRole inviterRole =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenantId, userId)
            .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED))
            .getRole();

    if (tenantRole == TenantRole.HQ_ADMIN) {
      if (inviterRole != TenantRole.HQ_ADMIN) {
        throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
      }
      return;
    }

    if (tenantRole != TenantRole.MEMBER || branchId == null || branchRole == null) {
      throw new IllegalArgumentException("Member invitations require a branch and a branch role");
    }

    if (inviterRole != TenantRole.HQ_ADMIN && branchRole != BranchRole.STAFF) {
      throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
    }

    membershipAccess.requireBranch(userId, tenantId, branchId, BranchAction.INVITE_STAFF);
  }

  private String normalizeAndValidateEmail(String email) {
    if (email == null) {
      throw new IllegalArgumentException("Email is required");
    }

    String normalizedEmail = User.normalizeEmail(email);

    if (normalizedEmail.isEmpty()) {
      throw new IllegalArgumentException("Email must not be empty");
    }

    if (normalizedEmail.length() > MAX_EMAIL_LENGTH) {
      throw new IllegalArgumentException("Email must not exceed 254 characters");
    }

    if (!StandardCharsets.US_ASCII.newEncoder().canEncode(normalizedEmail)) {
      throw new IllegalArgumentException("Email must contain only ASCII characters");
    }

    return normalizedEmail;
  }

  private String hashToken(String token) {
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }
}
