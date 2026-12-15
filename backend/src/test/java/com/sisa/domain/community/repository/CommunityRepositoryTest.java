package com.sisa.domain.community.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.entity.Comment;
import com.sisa.domain.community.entity.Post;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** コミュニティの Entity と Repository を実際の MySQL で確認するテスト。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class CommunityRepositoryTest {

  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private BoardRepository boardRepository;
  @Autowired private PostRepository postRepository;
  @Autowired private CommentRepository commentRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  private Long tenantAId;
  private Long tenantBId;
  private Long userAId;
  private Long userBId;
  private Long boardAId;

  /** 各テストの準備物: A社・B社、それぞれの社員1名、A社の全社掲示板 */
  @BeforeEach
  void setUp() {
    tenantAId = tenantRepository.saveAndFlush(Tenant.create("A社")).getId();
    tenantBId = tenantRepository.saveAndFlush(Tenant.create("B社")).getId();
    userAId = createUser("user-a@example.com");
    userBId = createUser("user-b@example.com");
    addMember(tenantAId, userAId);
    addMember(tenantBId, userBId);
    boardAId = boardRepository.saveAndFlush(Board.createTenantBoard(tenantAId, "全社掲示板")).getId();
  }

  // ===== ここにテストを書く =====

  @Test
  void savesPostAndFindsOnlyWithinTenant() {
    Long postId = savePost("会議のお知らせ");
    flushAndClear();

    Post found =
        postRepository.findByTenantIdAndIdAndDeletedAtIsNull(tenantAId, postId).orElseThrow();
    assertThat(found.getTitle()).isEqualTo("会議のお知らせ");
    assertThat(postRepository.findByTenantIdAndIdAndDeletedAtIsNull(tenantBId, postId)).isEmpty();
  }

  @Test
  void incrementsVersionWhenPostIsUpdated() {
    Long postId = savePost("会議のお知らせ");
    Post post = postRepository.findById(postId).orElseThrow();
    post.update("会議は10時から", "修正しました");
    flushAndClear();

    Post updated = postRepository.findById(postId).orElseThrow();
    assertThat(updated.getTitle()).isEqualTo("会議は10時から");
    assertThat(updated.getVersion()).isEqualTo(1L);
  }

  @Test
  void hidesSoftDeletedPostButKeepsRow() {
    Long postId = savePost("削除する投稿");
    Post post = postRepository.findById(postId).orElseThrow();
    post.delete(LocalDateTime.now());
    flushAndClear();

    assertThat(postRepository.findByTenantIdAndIdAndDeletedAtIsNull(tenantAId, postId)).isEmpty();

    Post deleted = postRepository.findById(postId).orElseThrow();
    assertThat(deleted.isDeleted()).isTrue();
  }

  @Test
  void listsCommentsOldestFirst() {
    Long postId = savePost("会議のお知らせ");
    Long first = saveComment(postId, "了解です");
    Long second = saveComment(postId, "何時からですか");
    flushAndClear();

    List<Comment> comments =
        commentRepository.findByTenantIdAndPostIdAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
            tenantAId, postId);

    assertThat(comments).hasSize(2);
    assertThat(comments.get(0).getId()).isEqualTo(first);
    assertThat(comments.get(1).getId()).isEqualTo(second);
  }

  @Test
  void hidesCommentWhenParentPostIsDeleted() {
    Long postId = savePost("会議のお知らせ");
    Long commentId = saveComment(postId, "了解です");
    Post post = postRepository.findById(postId).orElseThrow();
    post.delete(LocalDateTime.now());
    flushAndClear();

    assertThat(commentRepository.findActive(tenantAId, commentId)).isEmpty();
  }

  @Test
  void rejectsCommentOnOtherTenantPost() {
    Long postId = savePost("A社の投稿");

    assertThatThrownBy(
            () ->
                commentRepository.saveAndFlush(
                    Comment.create(tenantBId, postId, userBId, "B社からのコメント")))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void rejectsPostByUserWhoIsNotMember() {
    assertThatThrownBy(
            () ->
                postRepository.saveAndFlush(
                    Post.create(tenantAId, boardAId, userBId, "社外の投稿", "本文")))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void findsBoardsByScopeAndBranchWithinTenant() {
    Long branchId = branchRepository.saveAndFlush(Branch.create(tenantAId, "新宿店", null)).getId();
    Long branchBoardId =
        boardRepository
            .saveAndFlush(Board.createBranchBoard(tenantAId, branchId, "新宿店掲示板"))
            .getId();
    flushAndClear();

    assertThat(
            boardRepository
                .findByTenantIdAndScope(tenantAId, BoardScope.TENANT)
                .orElseThrow()
                .getId())
        .isEqualTo(boardAId);
    assertThat(boardRepository.findByTenantIdAndBranchId(tenantAId, branchId).orElseThrow().getId())
        .isEqualTo(branchBoardId);
    assertThat(boardRepository.findByTenantIdAndId(tenantBId, boardAId)).isEmpty();
  }

  @Test
  void recordsTimesAndFindsWithLock() {
    Long postId = savePost("会議のお知らせ");
    Long commentId = saveComment(postId, "了解です");
    flushAndClear();

    Post locked = postRepository.findForUpdate(tenantAId, postId).orElseThrow();
    assertThat(locked.getCreatedAt()).isNotNull();
    assertThat(locked.getUpdatedAt()).isNotNull();
    assertThat(commentRepository.findForUpdate(tenantAId, commentId)).isPresent();
    assertThat(commentRepository.findForUpdate(tenantBId, commentId)).isEmpty();
  }

  // ===== 準備用の道具 =====

  private Long createUser(String email) {
    return userRepository
        .saveAndFlush(User.createVerified(email, "テストユーザー", LocalDateTime.now()))
        .getId();
  }

  /** tenant_memberships の Entity がないため、テストでは SQL で直接登録する */
  private void addMember(Long tenantId, Long userId) {
    jdbcTemplate.update(
        "INSERT INTO tenant_memberships"
            + " (tenant_id, user_id, role, joined_at, created_at, updated_at)"
            + " VALUES (?, ?, 'MEMBER', NOW(6), NOW(6), NOW(6))",
        tenantId,
        userId);
  }

  /** A社の掲示板に社員Aの投稿を保存して ID を返す */
  private Long savePost(String title) {
    return postRepository
        .saveAndFlush(Post.create(tenantAId, boardAId, userAId, title, "本文です"))
        .getId();
  }

  /** A社の投稿に社員Aのコメントを保存して ID を返す */
  private Long saveComment(Long postId, String content) {
    return commentRepository
        .saveAndFlush(Comment.create(tenantAId, postId, userAId, content))
        .getId();
  }

  /** DB に送って記憶を消す(次の検索は DB から読み直す) */
  private void flushAndClear() {
    entityManager.flush();
    entityManager.clear();
  }
}
