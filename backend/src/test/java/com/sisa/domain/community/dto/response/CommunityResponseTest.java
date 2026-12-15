package com.sisa.domain.community.dto.response;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.entity.Comment;
import com.sisa.domain.community.entity.Post;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

class CommunityResponseTest {

  private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 9, 1, 0);
  private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 12, 9, 2, 30);

  @Test
  void usesCurrentBranchNameForBranchBoard() {
    Board board = Board.createBranchBoard(1L, 7L, "新宿店");
    ReflectionTestUtils.setField(board, "id", 20L);

    BoardResponse response = BoardResponse.from(board, "新宿南口店");

    assertThat(response.id()).isEqualTo("20");
    assertThat(response.scope()).isEqualTo(BoardScope.BRANCH);
    assertThat(response.branchId()).isEqualTo("7");
    assertThat(response.name()).isEqualTo("新宿南口店");
  }

  @Test
  void keepsTenantBoardName() {
    Board board = Board.createTenantBoard(1L, "全社掲示板");
    ReflectionTestUtils.setField(board, "id", 10L);

    BoardResponse response = BoardResponse.from(board, null);

    assertThat(response.branchId()).isNull();
    assertThat(response.name()).isEqualTo("全社掲示板");
  }

  @Test
  void convertsPostWithUtcTimesAndStringIds() {
    Post post = Post.create(1L, 20L, 2L, "ポスターについて", "質問があります");
    setSaved(post, 601L, 3L);
    AuthorResponse author = AuthorResponse.of(2L, "田中");

    PostResponse response = PostResponse.from(post, author, 1);

    assertThat(response.id()).isEqualTo("601");
    assertThat(response.boardId()).isEqualTo("20");
    assertThat(response.author().id()).isEqualTo("2");
    assertThat(response.commentCount()).isEqualTo(1);
    assertThat(response.version()).isEqualTo(3L);
    assertThat(response.createdAt()).isEqualTo(Instant.parse("2026-12-09T01:00:00Z"));
    assertThat(response.updatedAt()).isEqualTo(Instant.parse("2026-12-09T02:30:00Z"));
  }

  @Test
  void convertsComment() {
    Comment comment = Comment.create(1L, 601L, 2L, "了解です");
    setSaved(comment, 900L, 0L);

    CommentResponse response = CommentResponse.from(comment, AuthorResponse.of(2L, "田中"));

    assertThat(response.id()).isEqualTo("900");
    assertThat(response.postId()).isEqualTo("601");
    assertThat(response.content()).isEqualTo("了解です");
    assertThat(response.version()).isZero();
  }

  @Test
  void convertsPageToItems() {
    Post post = Post.create(1L, 20L, 2L, "タイトル", "本文");
    setSaved(post, 601L, 0L);
    var page = new PageImpl<>(List.of(post), PageRequest.of(1, 20), 21);

    PageResponse<PostSummaryResponse> response =
        PageResponse.from(
            page, item -> PostSummaryResponse.from(item, AuthorResponse.of(2L, "田中"), 0));

    assertThat(response.items()).extracting(PostSummaryResponse::id).containsExactly("601");
    assertThat(response.page()).isEqualTo(1);
    assertThat(response.size()).isEqualTo(20);
    assertThat(response.totalElements()).isEqualTo(21);
    assertThat(response.totalPages()).isEqualTo(2);
  }

  /** DB に保存したあとの状態(id・version・時刻)を手で入れる */
  private static void setSaved(Object entity, Long id, Long version) {
    ReflectionTestUtils.setField(entity, "id", id);
    ReflectionTestUtils.setField(entity, "version", version);
    ReflectionTestUtils.setField(entity, "createdAt", CREATED);
    ReflectionTestUtils.setField(entity, "updatedAt", UPDATED);
  }
}
