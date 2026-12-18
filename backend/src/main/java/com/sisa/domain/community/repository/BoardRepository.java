package com.sisa.domain.community.repository;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 掲示板の Repository。すべての検索に会社ID(tenantId)を含める。 */
public interface BoardRepository extends JpaRepository<Board, Long> {

  /** 会社内の掲示板を ID で探す */
  Optional<Board> findByTenantIdAndId(Long tenantId, Long id);

  /** 会社全体の掲示板を探す */
  Optional<Board> findByTenantIdAndScope(Long tenantId, BoardScope scope);

  /** 店舗の掲示板を探す */
  Optional<Board> findByTenantIdAndBranchId(Long tenantId, Long branchId);

  /** 会社の掲示板をすべて探す。全社掲示板が先に作られるため、ID 順に並べる */
  List<Board> findByTenantIdOrderByIdAsc(Long tenantId);

  /**
   * 掲示板がなければ作る（MySQL の INSERT ... ON DUPLICATE KEY UPDATE）。
   *
   * <p>同じ会社・店舗に同時に呼ばれても、UNIQUE (tenant_id, branch_key) により1件だけ作られ、例外にならない。
   * すでにある掲示板の名前・作成日時・更新日時は変えない（{@code id = id} は何も更新しない）。会社・店舗が存在しない場合は FK 違反で失敗する。
   *
   * <p>影響を受けた行数は JDBC の設定で変わるため、戻り値は返さない。
   */
  @Modifying(flushAutomatically = true)
  @Query(
      value =
          "INSERT INTO boards (tenant_id, branch_id, scope, name, created_at, updated_at)"
              + " VALUES (:tenantId, :branchId, :scope, :name, :now, :now)"
              + " ON DUPLICATE KEY UPDATE id = id",
      nativeQuery = true)
  void insertIfAbsent(
      @Param("tenantId") Long tenantId,
      @Param("branchId") Long branchId,
      @Param("scope") String scope,
      @Param("name") String name,
      @Param("now") LocalDateTime now);
}
