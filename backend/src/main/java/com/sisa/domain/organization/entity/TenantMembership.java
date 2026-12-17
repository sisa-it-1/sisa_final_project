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

@Entity
@Getter
@Table(name = "tenant_memberships")
public class TenantMembership extends BaseTimeEntity {
  protected TenantMembership() {}

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "user_id", nullable = false)
  private Long userId;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "role", nullable = false, length = 20)
  private TenantRole role;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private MembershipStatus status;

  @Column(name = "joined_at", nullable = false)
  private LocalDateTime joinedAt;

  @Column(name = "ended_at")
  private LocalDateTime endedAt;

  private TenantMembership(Long tenantId, Long userId, TenantRole role, LocalDateTime joinedAt) {
    if (tenantId == null) {
      throw new IllegalArgumentException("Tenant id cannot be null");
    }
    if (userId == null) {
      throw new IllegalArgumentException("User id cannot be null");
    }
    if (role == null) {
      throw new IllegalArgumentException("Role cannot be null");
    }
    if (joinedAt == null) {
      throw new IllegalArgumentException("Joined at cannot be null");
    }

    this.tenantId = tenantId;
    this.userId = userId;
    this.role = role;
    this.joinedAt = joinedAt;
    this.status = MembershipStatus.ACTIVE;
  }

  public static TenantMembership join(
      Long tenantId, Long userId, TenantRole role, LocalDateTime joinedAt) {
    return new TenantMembership(tenantId, userId, role, joinedAt);
  }

  public void changeRole(TenantRole newRole) {
    if (newRole == null) {
      throw new IllegalArgumentException("New role cannot be null");
    }
    this.role = newRole;
  }

  public void deactivate(LocalDateTime endedAt) {
    if (this.status == MembershipStatus.INACTIVE) {
      return;
    }
    if (endedAt == null) {
      throw new IllegalArgumentException("Ended at cannot be null");
    }
    if (endedAt.isBefore(this.joinedAt)) {
      throw new IllegalArgumentException("Ended at cannot be before joined at");
    }
    this.endedAt = endedAt;
    this.status = MembershipStatus.INACTIVE;
  }

  public void reactivate() {
    if (this.status == MembershipStatus.ACTIVE) {
      return;
    }
    this.endedAt = null;
    this.status = MembershipStatus.ACTIVE;
  }
}
