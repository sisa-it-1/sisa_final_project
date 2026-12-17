package com.sisa.domain.organization.entity;

import com.sisa.domain.user.entity.User;
import com.sisa.global.common.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "invitations")
@Getter
public class Invitation extends BaseTimeEntity {
  protected Invitation() {}

  private Invitation(
      Long tenantId,
      Long branchId,
      String email,
      TenantRole tenantRole,
      BranchRole branchRole,
      String tokenHash,
      Long invitedBy,
      LocalDateTime expiresAt) {

    if (tenantId == null || invitedBy == null || tenantRole == null || expiresAt == null) {
      throw new IllegalArgumentException(
          "Tenant ID, inviter ID, tenant role and expiration are required");
    }
    if (tenantRole == TenantRole.HQ_ADMIN && (branchId != null || branchRole != null)) {
      throw new IllegalArgumentException(
          "HQ admin invitations cannot specify a branch or branch role");
    }

    if (tenantRole == TenantRole.MEMBER && (branchId == null || branchRole == null)) {
      throw new IllegalArgumentException(
          "Member invitations require both a branch and a branch role");
    }

    if (email == null) {
      throw new IllegalArgumentException("Email is required");
    }

    String normalizedEmail = User.normalizeEmail(email);
    if (normalizedEmail.isEmpty()
        || normalizedEmail.length() > 254
        || !normalizedEmail.chars().allMatch(character -> character <= 127)) {
      throw new IllegalArgumentException("Email must contain 1 to 254 ASCII characters");
    }

    if (tokenHash == null || !tokenHash.matches("[0-9a-fA-F]{64}")) {
      throw new IllegalArgumentException("Token hash must contain 64 hexadecimal characters");
    }

    this.tenantId = tenantId;
    this.branchId = branchId;
    this.email = normalizedEmail;
    this.tenantRole = tenantRole;
    this.branchRole = branchRole;
    this.tokenHash = tokenHash;
    this.invitedBy = invitedBy;
    this.expiresAt = expiresAt;
    this.status = InvitationStatus.PENDING;
  }

  public static Invitation issue(
      Long tenantId,
      Long branchId,
      String email,
      TenantRole tenantRole,
      BranchRole branchRole,
      String tokenHash,
      Long invitedBy,
      LocalDateTime expiresAt) {
    return new Invitation(
        tenantId, branchId, email, tenantRole, branchRole, tokenHash, invitedBy, expiresAt);
  }

  public boolean isExpired(LocalDateTime now) {
    if (now == null) {
      throw new IllegalArgumentException("Current time cannot be null");
    }
    return !now.isBefore(this.expiresAt);
  }

  public void accept(Long userId, LocalDateTime acceptedAt) {
    if (this.status != InvitationStatus.PENDING) {
      throw new IllegalStateException("Only pending invitations can be accepted");
    }
    if (userId == null || acceptedAt == null) {
      throw new IllegalArgumentException("User ID or accepted At cannot be null");
    }
    if (isExpired(acceptedAt)) {
      throw new IllegalStateException("Invitation has expired");
    }
    if (getCreatedAt() != null && acceptedAt.isBefore(getCreatedAt())) {
      throw new IllegalArgumentException("Acceptance time cannot be before creation time");
    }
    this.acceptedBy = userId;
    this.acceptedAt = acceptedAt;
    this.status = InvitationStatus.ACCEPTED;
  }

  public void revoke() {
    if (this.status != InvitationStatus.PENDING) {
      throw new IllegalStateException("Only pending invitations can be revoked");
    }
    this.status = InvitationStatus.REVOKED;
  }

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "branch_id")
  private Long branchId;

  @Column(name = "email", nullable = false, length = 254)
  private String email;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "tenant_role", nullable = false, length = 20)
  private TenantRole tenantRole;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "branch_role", length = 20)
  private BranchRole branchRole;

  @JdbcTypeCode(SqlTypes.CHAR)
  @Column(name = "token_hash", nullable = false, length = 64)
  private String tokenHash;

  @Column(name = "invited_by", nullable = false)
  private Long invitedBy;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private InvitationStatus status;

  @Column(name = "expires_at", nullable = false)
  private LocalDateTime expiresAt;

  @Column(name = "accepted_by", nullable = true)
  private Long acceptedBy;

  @Column(name = "accepted_at", nullable = true)
  private LocalDateTime acceptedAt;
}
