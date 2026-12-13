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
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "branches")
@Getter
public class Branch extends BaseTimeEntity {
  protected Branch() {}

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "name", nullable = false, length = 100)
  private String name;

  @Column(name = "address", length = 255)
  private String address;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private OrganizationStatus status;

  public static Branch create(Long tenantId, String branchName, String address) {
    return new Branch(tenantId, branchName, address);
  }

  private Branch(Long tenantId, String branchName, String address) {

    if (tenantId == null) {
      throw new IllegalArgumentException("Tenant id cannot be null");
    }

    update(branchName, address);
    this.tenantId = tenantId;
    this.status = OrganizationStatus.ACTIVE;
  }

  public void update(String branchName, String address) {
    if (branchName == null) {
      throw new IllegalArgumentException("Branch name cannot be null");
    }

    String normalizedName = branchName.strip();

    if (normalizedName.isEmpty()) {
      throw new IllegalArgumentException("Branch name cannot be empty");
    }

    if (normalizedName.codePointCount(0, normalizedName.length()) > 100) {
      throw new IllegalArgumentException("Branch name cannot be longer than 100 characters");
    }

    if (address != null && address.codePointCount(0, address.length()) > 255) {
      throw new IllegalArgumentException("Address cannot be longer than 255 characters");
    }

    this.name = normalizedName;
    this.address = address;
  }
}
