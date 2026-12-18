package com.sisa.domain.community.repository;

import com.sisa.domain.community.entity.Post;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 投稿の Repository。削除済みの投稿は返さない。 */
public interface PostRepository extends JpaRepository<Post, Long> {

  /** 会社内の削除されていない投稿を ID で探す */
  Optional<Post> findByTenantIdAndIdAndDeletedAtIsNull(Long tenantId, Long id);

  /** 掲示板の投稿一覧(削除済みを除く、ページ単位) */
  Page<Post> findByTenantIdAndBoardIdAndDeletedAtIsNull(
      Long tenantId, Long boardId, Pageable pageable);

  /** 更新・削除用。他の人が同時に変更できないよう行をロックして探す */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select p from Post p"
          + " where p.tenantId = :tenantId and p.id = :id and p.deletedAt is null")
  Optional<Post> findForUpdate(@Param("tenantId") Long tenantId, @Param("id") Long id);
}
