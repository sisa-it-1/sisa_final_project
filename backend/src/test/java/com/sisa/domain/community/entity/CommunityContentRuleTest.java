package com.sisa.domain.community.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * 投稿・コメントの文字列ルール（空白・前後の空白の削除・長さ）の境界値を確認するテスト。
 *
 * <p>長さは API の {@code @Size} と同じく、前後の空白を削除する前の文字数で数える。
 */
class CommunityContentRuleTest {

  @Test
  void stripsSurroundingSpacesFromPost() {
    Post post = Post.create(1L, 1L, 1L, "  題名  ", "\n 本文 \t");

    assertThat(post.getTitle()).isEqualTo("題名");
    assertThat(post.getContent()).isEqualTo("本文");
  }

  @Test
  void rejectsBlankPost() {
    assertThatThrownBy(() -> Post.create(1L, 1L, 1L, "   ", "本文"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Post.create(1L, 1L, 1L, "題名", "\n\t "))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void checksPostLengthBeforeStripping() {
    assertThat(Post.create(1L, 1L, 1L, "a".repeat(200), "本").getTitle()).hasSize(200);
    assertThat(Post.create(1L, 1L, 1L, "題", "b".repeat(10000)).getContent()).hasSize(10000);

    assertThatThrownBy(() -> Post.create(1L, 1L, 1L, "a".repeat(201), "本"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Post.create(1L, 1L, 1L, "a".repeat(200) + " ", "本"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Post.create(1L, 1L, 1L, "題", "b".repeat(10001)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void stripsSurroundingSpacesFromComment() {
    Comment comment = Comment.create(1L, 1L, 1L, "  了解です  ");

    assertThat(comment.getContent()).isEqualTo("了解です");
  }

  @Test
  void rejectsBlankComment() {
    assertThatThrownBy(() -> Comment.create(1L, 1L, 1L, " \n\t "))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void checksCommentLengthBeforeStripping() {
    assertThat(Comment.create(1L, 1L, 1L, "c".repeat(2000)).getContent()).hasSize(2000);

    assertThatThrownBy(() -> Comment.create(1L, 1L, 1L, "c".repeat(2001)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Comment.create(1L, 1L, 1L, "c".repeat(2000) + " "))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
