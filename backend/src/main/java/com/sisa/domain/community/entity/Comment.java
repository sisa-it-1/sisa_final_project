package com.sisa.domain.community.entity;

import com.sisa.global.common.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;
import lombok.Getter;

/** 投稿へのコメント。原文のみ保存し、削除は deleted_at に時刻を入れる論理削除。 */
@Entity
@Table(name = "comments")
@Getter
public class Comment extends BaseTimeEntity {

  private static final int MAX_CONTENT_LENGTH = 2000;

  /** JPA が使う空のコンストラクタ。外からは使わない。 */
  protected Comment() {}

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "post_id", nullable = false)
  private Long postId;

  @Column(name = "author_id", nullable = false)
  private Long authorId;

  @Column(name = "content", nullable = false, columnDefinition = "TEXT")
  private String content;

  /** null なら削除されていないコメント */
  @Column(name = "deleted_at")
  private LocalDateTime deletedAt;

  /** 同時更新の衝突を検出するための番号。更新のたびに JPA が 1 ずつ増やす */
  @Version
  @Column(name = "version", nullable = false)
  private Long version;

  /** コメントを作る */
  public static Comment create(Long tenantId, Long postId, Long authorId, String content) {
    if (tenantId == null || postId == null || authorId == null) {
      throw new IllegalArgumentException("Tenant, post and author ids cannot be null");
    }
    Comment comment = new Comment();
    comment.tenantId = tenantId;
    comment.postId = postId;
    comment.authorId = authorId;
    comment.update(content);
    return comment;
  }

  /** 本文(1〜2,000文字)を変更する */
  public void update(String content) {
    if (content == null || content.isBlank()) {
      throw new IllegalArgumentException("Content cannot be empty");
    }
    if (content.length() > MAX_CONTENT_LENGTH) {
      throw new IllegalArgumentException("Content is too long");
    }
    this.content = content.strip();
  }

  /** 論理削除する(行は残し、削除時刻だけを記録する) */
  public void delete(LocalDateTime deletedAt) {
    this.deletedAt = deletedAt;
  }

  /** 削除済みかどうか */
  public boolean isDeleted() {
    return deletedAt != null;
  }
}
