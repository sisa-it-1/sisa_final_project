package com.sisa.domain.organization.entity;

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

@Getter
@Entity
@Table(name = "branch_memberships")
public class BranchMembership extends BaseTimeEntity {

  protected BranchMembership() {}

  private BranchMembership(
      Long tenantId,
      Long branchId,
      Long tenantMembershipId,
      BranchRole role,
      LocalDateTime assignedAt) {

    if (tenantId == null) {
      throw new IllegalArgumentException("Tenant id cannot be null");
    }
    if (branchId == null) {
      throw new IllegalArgumentException("Branch id cannot be null");
    }
    if (tenantMembershipId == null) {
      throw new IllegalArgumentException("Tenant Membership id cannot be null");
    }
    if (role == null) {
      throw new IllegalArgumentException("Role cannot be null");
    }
    if (assignedAt == null) {
      throw new IllegalArgumentException("Assigned At cannot be null");
    }

    this.tenantId = tenantId;
    this.branchId = branchId;
    this.tenantMembershipId = tenantMembershipId;
    this.role = role;
    this.status = MembershipStatus.ACTIVE;
    this.assignedAt = assignedAt;
  }

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "branch_id", nullable = false)
  private Long branchId;

  @Column(name = "tenant_membership_id", nullable = false)
  private Long tenantMembershipId;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "role", nullable = false, length = 20)
  private BranchRole role;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private MembershipStatus status;

  @Column(name = "assigned_at", nullable = false)
  private LocalDateTime assignedAt;

  @Column(name = "unassigned_at")
  private LocalDateTime unassignedAt;

  public static BranchMembership assign(
      Long tenantId,
      Long branchId,
      Long tenantMembershipId,
      BranchRole role,
      LocalDateTime assignedAt) {
    return new BranchMembership(tenantId, branchId, tenantMembershipId, role, assignedAt);
  }

  public void unassign(LocalDateTime unassignedAt) {
    if (this.status == MembershipStatus.INACTIVE) {
      return;
    }
    if (unassignedAt == null) {
      throw new IllegalArgumentException("Unassigned time cannot be null");
    }
    if (unassignedAt.isBefore(this.assignedAt)) {
      throw new IllegalArgumentException("Unassigned time cannot be before assigned time");
    }
    this.unassignedAt = unassignedAt;
    this.status = MembershipStatus.INACTIVE;
  }

  public void reactivate(LocalDateTime assignedAt) {
    if (this.status == MembershipStatus.ACTIVE) {
      return;
    }
    if (assignedAt == null) {
      throw new IllegalArgumentException("Reassignment time cannot be null");
    }
    if (assignedAt.isBefore(this.unassignedAt)) {
      throw new IllegalArgumentException("Reassignment time cannot be before unassigned time");
    }
    this.assignedAt = assignedAt;
    this.unassignedAt = null;
    this.status = MembershipStatus.ACTIVE;
  }

  public void changeRole(BranchRole newRole) {
    if (newRole == null) {
      throw new IllegalArgumentException("New role cannot be null");
    }

    this.role = newRole;
  }
}
