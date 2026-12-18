package com.sisa.domain.organization.service;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.dto.response.InvitationAcceptanceResponse;
import com.sisa.domain.organization.dto.response.InvitationResponse;
import com.sisa.domain.organization.dto.response.InvitationSummary;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.Invitation;
import com.sisa.domain.organization.entity.InvitationStatus;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.InvitationRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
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
  private final BranchMembershipRepository branchMembershipRepository;
  private final TenantMembershipRepository tenantMembershipRepository;
  private final TenantRepository tenantRepository;
  private final InvitationRepository invitationRepository;
  private final UserRepository userRepository;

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

  @Transactional(readOnly = true)
  public Page<InvitationSummary> list(
      Long userId, Long tenantId, Long branchId, InvitationStatus status, Pageable pageable) {
    membershipAccess.requireTenant(userId, tenantId);
    TenantMembership membership = requireActiveMembership(userId, tenantId);

    Pageable listPage = pageable;
    if (pageable.isPaged() && pageable.getSort().isUnsorted()) {
      listPage =
          PageRequest.of(
              pageable.getPageNumber(),
              pageable.getPageSize(),
              Sort.by(Sort.Direction.DESC, "createdAt", "id"));
    }

    Page<Invitation> invitations;
    if (membership.getRole() == TenantRole.HQ_ADMIN) {
      invitations =
          invitationRepository.findInvitationsForHqAdmin(tenantId, branchId, status, listPage);
    } else {
      boolean managesBranch =
          branchMembershipRepository
              .findByTenantIdAndTenantMembershipIdAndStatus(
                  tenantId, membership.getId(), MembershipStatus.ACTIVE)
              .stream()
              .anyMatch(assignment -> assignment.getRole() == BranchRole.MANAGER);
      if (!managesBranch) {
        throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
      }
      if (branchId != null) {
        membershipAccess.requireBranch(userId, tenantId, branchId, BranchAction.INVITE_STAFF);
      }
      invitations =
          invitationRepository.findInvitationsForManager(
              tenantId, membership.getId(), branchId, status, listPage);
    }

    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    return invitations.map(invitation -> toSummary(invitation, now));
  }

  @Transactional
  public InvitationSummary revoke(Long userId, Long tenantId, Long invitationId) {
    membershipAccess.requireTenant(userId, tenantId);
    Invitation invitation =
        invitationRepository
            .findByTenantIdAndIdForUpdate(tenantId, invitationId)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.NOT_FOUND));

    if (invitation.getBranchId() == null) {
      if (requireActiveMembership(userId, tenantId).getRole() != TenantRole.HQ_ADMIN) {
        throw new BusinessException(OrganizationErrorCode.FORBIDDEN);
      }
    } else {
      membershipAccess.requireBranch(
          userId, tenantId, invitation.getBranchId(), BranchAction.INVITE_STAFF);
    }

    if (invitation.getStatus() != InvitationStatus.PENDING) {
      throw new BusinessException(OrganizationErrorCode.STATE_CONFLICT);
    }
    invitation.revoke();
    return toSummary(invitation, LocalDateTime.now(ZoneOffset.UTC));
  }

  private InvitationSummary toSummary(Invitation invitation, LocalDateTime now) {
    return new InvitationSummary(
        invitation.getId().toString(),
        invitation.getEmail(),
        invitation.getStatus(),
        invitation.isExpired(now),
        invitation.getExpiresAt().toInstant(ZoneOffset.UTC));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public InvitationAcceptanceResponse accept(Long userId, String token) {
    if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) {
      throw new BusinessException(OrganizationErrorCode.INVITATION_INVALID);
    }
    if (userId == null) {
      throw new BusinessException(OrganizationErrorCode.INVITATION_FORBIDDEN);
    }
    User invitee =
        userRepository
            .findByIdForUpdate(userId)
            .filter(User::isActive)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.INVITATION_FORBIDDEN));

    String tokenHash = hashToken(token);
    Long tenantId =
        invitationRepository
            .findTenantIdByTokenHash(tokenHash)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.INVITATION_INVALID));
    tenantRepository
        .findForUpdate(tenantId)
        .filter(tenant -> tenant.getStatus() == OrganizationStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.INVITATION_INVALID));
    Invitation invitation =
        invitationRepository
            .findByTokenHashForUpdate(tokenHash)
            .orElseThrow(() -> new BusinessException(OrganizationErrorCode.INVITATION_INVALID));

    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    if (invitation.getStatus() != InvitationStatus.PENDING || invitation.isExpired(now)) {
      throw new BusinessException(OrganizationErrorCode.INVITATION_INVALID);
    }
    if (!invitation.getEmail().equals(invitee.getEmail())) {
      throw new BusinessException(OrganizationErrorCode.INVITATION_FORBIDDEN);
    }
    try {
      membershipAccess.requireTenant(invitation.getInvitedBy(), tenantId);
      requireIssuePermission(
          invitation.getInvitedBy(),
          tenantId,
          invitation.getTenantRole(),
          invitation.getBranchId(),
          invitation.getBranchRole());
    } catch (BusinessException exception) {
      throw new BusinessException(OrganizationErrorCode.INVITATION_FORBIDDEN);
    }
    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenantId, userId)
            .map(
                existing -> {
                  if (existing.getStatus() == MembershipStatus.ACTIVE
                      || existing.getRole() != invitation.getTenantRole()) {
                    throw new BusinessException(OrganizationErrorCode.MEMBERSHIP_CONFLICT);
                  }
                  existing.reactivate();
                  return existing;
                })
            .orElseGet(
                () ->
                    tenantMembershipRepository.saveAndFlush(
                        TenantMembership.join(tenantId, userId, invitation.getTenantRole(), now)));
    Long branchId = invitation.getBranchId();
    if (branchId != null) {
      var assignment =
          branchMembershipRepository.findByTenantIdAndBranchIdAndTenantMembershipId(
              tenantId, branchId, membership.getId());
      if (assignment.isPresent()) {
        BranchMembership existing = assignment.get();
        if (existing.getRole() != invitation.getBranchRole()) {
          throw new BusinessException(OrganizationErrorCode.MEMBERSHIP_CONFLICT);
        }
        existing.reactivate(now);
      } else {
        branchMembershipRepository.save(
            BranchMembership.assign(
                tenantId, branchId, membership.getId(), invitation.getBranchRole(), now));
      }
    }
    invitation.accept(userId, now);
    return new InvitationAcceptanceResponse(
        tenantId.toString(),
        membership.getId().toString(),
        branchId == null ? null : branchId.toString(),
        invitation.getStatus());
  }

  private TenantMembership requireActiveMembership(Long userId, Long tenantId) {
    return tenantMembershipRepository
        .findByTenantIdAndUserId(tenantId, userId)
        .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
        .orElseThrow(() -> new BusinessException(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  private void requireIssuePermission(
      Long userId, Long tenantId, TenantRole tenantRole, Long branchId, BranchRole branchRole) {
    TenantRole inviterRole = requireActiveMembership(userId, tenantId).getRole();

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
