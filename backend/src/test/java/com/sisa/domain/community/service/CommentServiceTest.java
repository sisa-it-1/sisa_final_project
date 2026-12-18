package com.sisa.domain.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.entity.Comment;
import com.sisa.domain.community.error.CommunityErrorCode;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.transaction.Transactional;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** CommentService の作成・一覧・修正・削除と、親投稿の削除との関係を実際の MySQL で確認するテスト。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class CommentServiceTest {

  @Autowired private CommentService commentService;
  @Autowired private PostService postService;
  @Autowired private BoardService boardService;
  @Autowired private BoardRepository boardRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  private Long tenantAId;
  private Long tenantBId;
  private Long writerId;
  private Long otherId;
  private Long postId;

  /** 準備物: A社と B社、A社の社員2名(作成者と他の人)、A社の全社掲示板と投稿1件 */
  @BeforeEach
  void setUp() {
    tenantAId = tenantRepository.saveAndFlush(Tenant.create("A社")).getId();
    tenantBId = tenantRepository.saveAndFlush(Tenant.create("B社")).getId();
    writerId = createUser("writer@example.com");
    otherId = createUser("other@example.com");
    addMember(tenantAId, writerId);
    addMember(tenantAId, otherId);
    boardService.ensureTenantBoard(tenantAId);
    Long boardId =
        boardRepository.findByTenantIdAndScope(tenantAId, BoardScope.TENANT).orElseThrow().getId();
    postId = postService.create(tenantAId, writerId, boardId, "会議のお知らせ", "本文です").getId();
  }

  @Test
  void createsCommentsAndListsOldestFirst() {
    Long first = createComment("了解です");
    Long second = createComment("何時からですか");

    List<Comment> comments = commentService.list(tenantAId, writerId, postId, 0, 20).getContent();
    assertThat(comments).extracting(Comment::getId).containsExactly(first, second);
    assertThat(comments.get(0).getAuthorId()).isEqualTo(writerId);
  }

  @Test
  void rejectsEmptyContent() {
    assertThatThrownBy(() -> commentService.create(tenantAId, writerId, postId, " "))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommonErrorCode.VALIDATION_FAILED);
  }

  @Test
  void rejectsTooLongContent() {
    String tooLong = "あ".repeat(2001);

    assertThatThrownBy(() -> commentService.create(tenantAId, writerId, postId, tooLong))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommonErrorCode.VALIDATION_FAILED);
  }

  @Test
  void rejectsCommentOnDeletedPost() {
    postService.delete(tenantAId, writerId, postId, 0L);

    assertThatThrownBy(() -> commentService.create(tenantAId, writerId, postId, "了解です"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void rejectsListForOtherTenant() {
    createComment("了解です");

    assertThatThrownBy(() -> commentService.list(tenantBId, writerId, postId, 0, 20))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void editsCommentAndIncrementsVersion() {
    Long commentId = createComment("了解です");

    Comment edited = commentService.edit(tenantAId, writerId, commentId, 0L, "了解しました");

    assertThat(edited.getContent()).isEqualTo("了解しました");
    assertThat(edited.getVersion()).isEqualTo(1L);
    assertThat(edited.getAuthorId()).isEqualTo(writerId);
  }

  @Test
  void rejectsEditByOtherUser() {
    Long commentId = createComment("了解です");

    assertThatThrownBy(() -> commentService.edit(tenantAId, otherId, commentId, 0L, "乗っ取り"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.FORBIDDEN);
  }

  @Test
  void rejectsEditWithOldVersion() {
    Long commentId = createComment("了解です");
    commentService.edit(tenantAId, writerId, commentId, 0L, "1回目の修正");

    assertThatThrownBy(() -> commentService.edit(tenantAId, writerId, commentId, 0L, "古い画面から"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.STATE_CONFLICT);
  }

  @Test
  void rejectsListOfDeletedPost() {
    createComment("了解です");
    postService.delete(tenantAId, writerId, postId, 0L);

    // 削除済み投稿のコメントは一覧 API からも返さない
    assertThatThrownBy(() -> commentService.list(tenantAId, writerId, postId, 0, 20))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void rejectsCommentChangeWithoutVersion() {
    Long commentId = createComment("了解です");

    assertThatThrownBy(() -> commentService.edit(tenantAId, writerId, commentId, null, "修正"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommonErrorCode.VALIDATION_FAILED);
    assertThatThrownBy(() -> commentService.delete(tenantAId, writerId, commentId, null))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommonErrorCode.VALIDATION_FAILED);
  }

  @Test
  void rejectsEditAfterPostDeleted() {
    Long commentId = createComment("了解です");
    postService.delete(tenantAId, writerId, postId, 0L);

    assertThatThrownBy(() -> commentService.edit(tenantAId, writerId, commentId, 0L, "修正"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void deletesCommentAndKeepsCountEqualToList() {
    Long kept = createComment("残すコメント");
    Long removed = createComment("消すコメント");

    commentService.delete(tenantAId, writerId, removed, 0L);

    List<Comment> comments = commentService.list(tenantAId, writerId, postId, 0, 20).getContent();
    assertThat(comments).extracting(Comment::getId).containsExactly(kept);
    assertThat(commentService.countActive(tenantAId, postId)).isEqualTo(comments.size());
  }

  @Test
  void rejectsCommentByNonMember() {
    Long outsiderId = createUser("outsider@example.com");

    assertThatThrownBy(() -> commentService.create(tenantAId, outsiderId, postId, "失礼します"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  @Test
  void rejectsListByNonMember() {
    Long outsiderId = createUser("outsider@example.com");

    assertThatThrownBy(() -> commentService.list(tenantAId, outsiderId, postId, 0, 20))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  // ===== 準備用の道具 =====

  private Long createComment(String content) {
    return commentService.create(tenantAId, writerId, postId, content).getId();
  }

  private Long createUser(String email) {
    return userRepository
        .saveAndFlush(User.createVerified(email, "テストユーザー", LocalDateTime.now()))
        .getId();
  }

  /** tenant_memberships の Entity がまだないため、テストでは SQL で直接登録する */
  private void addMember(Long tenantId, Long userId) {
    jdbcTemplate.update(
        "INSERT INTO tenant_memberships"
            + " (tenant_id, user_id, role, joined_at, created_at, updated_at)"
            + " VALUES (?, ?, 'MEMBER', NOW(6), NOW(6), NOW(6))",
        tenantId,
        userId);
  }
}
