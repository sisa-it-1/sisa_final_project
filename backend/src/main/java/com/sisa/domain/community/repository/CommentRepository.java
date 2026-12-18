package com.sisa.domain.community.repository;

import com.sisa.domain.community.entity.Comment;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** コメントの Repository。親の投稿が削除済みならコメントも返さない。 */
public interface CommentRepository extends JpaRepository<Comment, Long> {

  /** 投稿のコメント一覧(削除済みを除く、古い順) */
  List<Comment> findByTenantIdAndPostIdAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
      Long tenantId, Long postId);

  /** 投稿のコメント一覧(削除済みを除く、ページ単位。並び順は Pageable で指定する) */
  Page<Comment> findByTenantIdAndPostIdAndDeletedAtIsNull(
      Long tenantId, Long postId, Pageable pageable);

  /** 投稿の有効なコメント数(削除済みを除く) */
  long countByTenantIdAndPostIdAndDeletedAtIsNull(Long tenantId, Long postId);

  /** コメントを直接探す。親の投稿も同じ会社で、削除されていないことを確認する */
  @Query(
      "select c from Comment c"
          + " join Post p on p.id = c.postId and p.tenantId = c.tenantId"
          + " where c.tenantId = :tenantId and c.id = :id"
          + " and c.deletedAt is null and p.deletedAt is null")
  Optional<Comment> findActive(@Param("tenantId") Long tenantId, @Param("id") Long id);

  /** 修正・削除の前に、親の投稿 ID だけを取得する。Comment を持たないので、後の findForUpdate が最新の version を読む */
  @Query(
      "select c.postId from Comment c"
          + " join Post p on p.id = c.postId and p.tenantId = c.tenantId"
          + " where c.tenantId = :tenantId and c.id = :id"
          + " and c.deletedAt is null and p.deletedAt is null")
  Optional<Long> findActivePostId(@Param("tenantId") Long tenantId, @Param("id") Long id);

  /** 更新・削除用。行をロックして探す(親の投稿の確認も含む) */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      "select c from Comment c"
          + " join Post p on p.id = c.postId and p.tenantId = c.tenantId"
          + " where c.tenantId = :tenantId and c.id = :id"
          + " and c.deletedAt is null and p.deletedAt is null")
  Optional<Comment> findForUpdate(@Param("tenantId") Long tenantId, @Param("id") Long id);
}
