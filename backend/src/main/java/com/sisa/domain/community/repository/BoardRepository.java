package com.sisa.domain.community.repository;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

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
}
