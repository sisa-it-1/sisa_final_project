package com.sisa.domain.community.entity;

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

/** 掲示板。会社全体の掲示板と店舗ごとの掲示板がある。 branch_key はDBが自動で計算する列のため、Entityには持たない。 */
@Entity
@Table(name = "boards")
@Getter
public class Board extends BaseTimeEntity {

  private static final int MAX_NAME_LENGTH = 100;

  /** JPA が使う空のコンストラクタ。外からは使わない。 */
  protected Board() {}

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  /** 会社全体の掲示板では null */
  @Column(name = "branch_id")
  private Long branchId;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "scope", nullable = false, length = 20)
  private BoardScope scope;

  @Column(name = "name", nullable = false, length = 100)
  private String name;

  /** 会社全体の掲示板を作る */
  public static Board createTenantBoard(Long tenantId, String name) {
    return new Board(tenantId, null, BoardScope.TENANT, name);
  }

  /** 店舗の掲示板を作る */
  public static Board createBranchBoard(Long tenantId, Long branchId, String name) {
    return new Board(tenantId, branchId, BoardScope.BRANCH, name);
  }

  private Board(Long tenantId, Long branchId, BoardScope scope, String name) {
    if (tenantId == null) {
      throw new IllegalArgumentException("Tenant id cannot be null");
    }
    if (scope == BoardScope.BRANCH && branchId == null) {
      throw new IllegalArgumentException("Branch id is required for a branch board");
    }
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("Board name cannot be empty");
    }
    String stripped = name.strip();
    if (stripped.length() > MAX_NAME_LENGTH) {
      throw new IllegalArgumentException("Board name is too long");
    }
    this.tenantId = tenantId;
    this.branchId = branchId;
    this.scope = scope;
    this.name = stripped;
  }
}
