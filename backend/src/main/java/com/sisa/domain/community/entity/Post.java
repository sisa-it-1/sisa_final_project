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

/** 掲示板の投稿。原文のみ保存し、削除は deleted_at に時刻を入れる論理削除。 */
@Entity
@Table(name = "posts")
@Getter
public class Post extends BaseTimeEntity {

  /** JPA が使う空のコンストラクタ。外からは使わない。 */
  protected Post() {}

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "board_id", nullable = false)
  private Long boardId;

  @Column(name = "author_id", nullable = false)
  private Long authorId;

  @Column(name = "title", nullable = false, length = 200)
  private String title;

  @Column(name = "content", nullable = false, columnDefinition = "TEXT")
  private String content;

  /** null なら削除されていない投稿 */
  @Column(name = "deleted_at")
  private LocalDateTime deletedAt;

  /** 同時更新の衝突を検出するための番号。更新のたびに JPA が 1 ずつ増やす */
  @Version
  @Column(name = "version", nullable = false)
  private Long version;

  /** 投稿を作る */
  public static Post create(
      Long tenantId, Long boardId, Long authorId, String title, String content) {
    if (tenantId == null || boardId == null || authorId == null) {
      throw new IllegalArgumentException("Tenant, board and author ids cannot be null");
    }
    Post post = new Post();
    post.tenantId = tenantId;
    post.boardId = boardId;
    post.authorId = authorId;
    post.update(title, content);
    return post;
  }

  /** タイトル(1〜200文字)と本文(1〜10,000文字)を変更する */
  public void update(String title, String content) {
    if (title == null || title.isBlank()) {
      throw new IllegalArgumentException("Title cannot be empty");
    }
    if (title.length() > 200) {
      throw new IllegalArgumentException("Title is too long");
    }
    if (content == null || content.isBlank()) {
      throw new IllegalArgumentException("Content cannot be empty");
    }
    if (content.length() > 10000) {
      throw new IllegalArgumentException("Content is too long");
    }
    this.title = title.strip();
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
