package com.sisa.domain.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.entity.Post;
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

/** PostService の作成・取得・一覧・修正・削除を実際の MySQL で確認するテスト。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class PostServiceTest {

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
  private Long boardAId;

  /** 準備物: A社と B社、A社の社員2名(作成者と他の人)、A社の全社掲示板 */
  @BeforeEach
  void setUp() {
    tenantAId = tenantRepository.saveAndFlush(Tenant.create("A社")).getId();
    tenantBId = tenantRepository.saveAndFlush(Tenant.create("B社")).getId();
    writerId = createUser("writer@example.com");
    otherId = createUser("other@example.com");
    addMember(tenantAId, writerId);
    addMember(tenantAId, otherId);
    boardService.ensureTenantBoard(tenantAId);
    boardAId =
        boardRepository.findByTenantIdAndScope(tenantAId, BoardScope.TENANT).orElseThrow().getId();
  }

  @Test
  void createsPostAndGetsIt() {
    Long postId = createPost("会議のお知らせ");

    Post found = postService.get(tenantAId, postId);
    assertThat(found.getTitle()).isEqualTo("会議のお知らせ");
    assertThat(found.getAuthorId()).isEqualTo(writerId);
  }

  @Test
  void rejectsEmptyTitle() {
    assertThatThrownBy(() -> postService.create(tenantAId, writerId, boardAId, "", "本文"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommonErrorCode.VALIDATION_FAILED);
  }

  @Test
  void rejectsPostOnOtherTenantBoard() {
    assertThatThrownBy(() -> postService.create(tenantBId, writerId, boardAId, "題名", "本文"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void listsNewestFirst() {
    Long older = createPost("古い投稿");
    Long newer = createPost("新しい投稿");

    List<Post> posts = postService.list(tenantAId, writerId, boardAId, 0, 20).getContent();
    assertThat(posts).hasSize(2);
    assertThat(posts.get(0).getId()).isEqualTo(newer);
    assertThat(posts.get(1).getId()).isEqualTo(older);
  }

  @Test
  void editsOnlyGivenFieldAndIncrementsVersion() {
    Long postId = createPost("会議のお知らせ");

    Post edited = postService.edit(tenantAId, writerId, postId, 0L, "会議は10時から", null);

    assertThat(edited.getTitle()).isEqualTo("会議は10時から");
    assertThat(edited.getContent()).isEqualTo("本文です");
    assertThat(edited.getVersion()).isEqualTo(1L);
    assertThat(edited.getAuthorId()).isEqualTo(writerId);
  }

  @Test
  void rejectsEditByOtherUser() {
    Long postId = createPost("会議のお知らせ");

    assertThatThrownBy(() -> postService.edit(tenantAId, otherId, postId, 0L, "乗っ取り", null))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.FORBIDDEN);
  }

  @Test
  void rejectsEditWithOldVersion() {
    Long postId = createPost("会議のお知らせ");
    postService.edit(tenantAId, writerId, postId, 0L, "1回目の修正", null);

    assertThatThrownBy(() -> postService.edit(tenantAId, writerId, postId, 0L, "古い画面から", null))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.STATE_CONFLICT);
  }

  @Test
  void deletesPostAndHidesIt() {
    Long postId = createPost("削除する投稿");

    postService.delete(tenantAId, writerId, postId, 0L);

    assertThatThrownBy(() -> postService.get(tenantAId, postId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void keepsVersionWhenEditedWithSameContent() {
    Long postId = createPost("会議のお知らせ");

    // 内容が変わらない編集は「変更なし」として扱い、version は進めない（仕様）
    Post edited = postService.edit(tenantAId, writerId, postId, 0L, "会議のお知らせ", "本文です");

    assertThat(edited.getVersion()).isEqualTo(0L);
  }

  @Test
  void rejectsEditAndDeleteOfDeletedPost() {
    Long postId = createPost("削除する投稿");
    postService.delete(tenantAId, writerId, postId, 0L);

    assertThatThrownBy(() -> postService.edit(tenantAId, writerId, postId, 1L, "再編集", null))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
    assertThatThrownBy(() -> postService.delete(tenantAId, writerId, postId, 1L))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void rejectsChangeWithoutVersion() {
    Long postId = createPost("会議のお知らせ");

    assertThatThrownBy(() -> postService.edit(tenantAId, writerId, postId, null, "修正", null))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommonErrorCode.VALIDATION_FAILED);
    assertThatThrownBy(() -> postService.delete(tenantAId, writerId, postId, null))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommonErrorCode.VALIDATION_FAILED);
  }

  @Test
  void rejectsInvalidPageOrSize() {
    for (int[] pageAndSize : new int[][] {{-1, 20}, {0, 0}, {0, 101}}) {
      assertThatThrownBy(
              () -> postService.list(tenantAId, writerId, boardAId, pageAndSize[0], pageAndSize[1]))
          .isInstanceOf(BusinessException.class)
          .extracting("errorCode")
          .isEqualTo(CommonErrorCode.VALIDATION_FAILED);
    }
  }

  @Test
  void rejectsDeleteByOtherUser() {
    Long postId = createPost("会議のお知らせ");

    assertThatThrownBy(() -> postService.delete(tenantAId, otherId, postId, 0L))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.FORBIDDEN);
    assertThat(postService.get(tenantAId, postId).getTitle()).isEqualTo("会議のお知らせ");
  }

  @Test
  void hidesPostOfOtherTenantFromChanges() {
    Long postId = createPost("会議のお知らせ");

    assertThatThrownBy(() -> postService.edit(tenantBId, writerId, postId, 0L, "修正", null))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
    assertThatThrownBy(() -> postService.delete(tenantBId, writerId, postId, 0L))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void memberReadsOthersPost() {
    Long postId = createPost("会議のお知らせ");

    Post found = postService.read(tenantAId, otherId, postId);

    assertThat(found.getId()).isEqualTo(postId);
  }

  @Test
  void rejectsReadByNonMember() {
    Long postId = createPost("会議のお知らせ");
    Long outsiderId = createUser("outsider@example.com");

    assertThatThrownBy(() -> postService.read(tenantAId, outsiderId, postId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  @Test
  void rejectsCreateByNonMember() {
    Long outsiderId = createUser("outsider@example.com");

    assertThatThrownBy(() -> postService.create(tenantAId, outsiderId, boardAId, "題名", "本文"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  // ===== 準備用の道具 =====

  private Long createPost(String title) {
    return postService.create(tenantAId, writerId, boardAId, title, "本文です").getId();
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
