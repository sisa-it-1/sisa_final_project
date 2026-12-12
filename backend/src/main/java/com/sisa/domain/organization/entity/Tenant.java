package com.sisa.domain.organization.entity;

import com.sisa.global.common.entity.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "tenants")
@Getter
public class Tenant extends BaseTimeEntity {

  protected Tenant() {}

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "name", nullable = false, length = 100)
  private String name;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private OrganizationStatus status;

  public static Tenant create(String tenantName) {
    return new Tenant(tenantName);
  }

  private Tenant(String tenantName) {
    rename(tenantName);
    this.status = OrganizationStatus.ACTIVE;
  }

  public void rename(String tenantName) {
    if (tenantName == null) {
      throw new IllegalArgumentException("Tenant name cannot be null");
    }

    String normalizedName = tenantName.strip();

    if (normalizedName.isEmpty()) {
      throw new IllegalArgumentException("the company(tenant) name is required.");
    }

    if (normalizedName.codePointCount(0, normalizedName.length()) > 100) {
      throw new IllegalArgumentException("the company(tenant) text must be within 100 characters.");
    }

    this.name = normalizedName;
  }
}
