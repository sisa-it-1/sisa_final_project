package com.sisa.domain.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.community.dto.response.CommentTranslationResponse;
import com.sisa.domain.community.dto.response.PostTranslationResponse;
import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.error.CommunityErrorCode;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.community.repository.CommentRepository;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.translation.client.FakeTranslationClient;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.domain.translation.ratelimit.TranslationRateLimiter;
import com.sisa.domain.translation.service.TranslationService;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.transaction.Transactional;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 投稿・コメントの翻訳を、実際の MySQL と FakeTranslationClient（API キー不要）で確認するテスト。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class CommunityTranslationServiceTest {

  @Autowired private PostService postService;
  @Autowired private CommentService commentService;
  @Autowired private BoardService boardService;
  @Autowired private BoardRepository boardRepository;
  @Autowired private CommentRepository commentRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private TranslationRateLimiter rateLimiter;
  @Autowired private StringRedisTemplate redisTemplate;

  private FakeTranslationClient fakeClient;
  private CommunityTranslationService translationService;
  private Long tenantAId;
  private Long tenantBId;
  private Long writerId;
  private Long postId;

  /** 準備物: A社と B社、A社の社員1名、全社掲示板の投稿1件。翻訳クライアントはテストごとに新しく作る */
  @BeforeEach
  void setUp() {
    fakeClient = new FakeTranslationClient();
    translationService =
        new CommunityTranslationService(
            postService, commentRepository, new TranslationService(fakeClient), rateLimiter);

    tenantAId = tenantRepository.saveAndFlush(Tenant.create("A社")).getId();
    tenantBId = tenantRepository.saveAndFlush(Tenant.create("B社")).getId();
    writerId = createUser("writer@example.com");
    addMember(tenantAId, writerId);
    boardService.ensureTenantBoard(tenantAId);
    Long boardId =
        boardRepository.findByTenantIdAndScope(tenantAId, BoardScope.TENANT).orElseThrow().getId();
    postId = postService.create(tenantAId, writerId, boardId, "会議のお知らせ", "本文です").getId();
  }

  @Test
  void translatesPostTitleAndContent() {
    PostTranslationResponse response =
        translationService.translatePost(tenantAId, writerId, postId, "ko");

    assertThat(response.postId()).isEqualTo(String.valueOf(postId));
    assertThat(response.sourceVersion()).isZero();
    assertThat(response.targetLanguage()).isEqualTo("ko");
    assertThat(response.translatedTitle()).isEqualTo("[ko] 会議のお知らせ");
    assertThat(response.translatedContent()).isEqualTo("[ko] 本文です");
    assertThat(fakeClient.getCallCount()).isEqualTo(2);
  }

  @Test
  void returnsVersionOfEditedPost() {
    postService.edit(tenantAId, writerId, postId, 0L, "会議の変更", null);

    PostTranslationResponse response =
        translationService.translatePost(tenantAId, writerId, postId, "en");

    assertThat(response.sourceVersion()).isEqualTo(1L);
    assertThat(response.translatedTitle()).isEqualTo("[en] 会議の変更");
  }

  @Test
  void translatesComment() {
    Long commentId = commentService.create(tenantAId, writerId, postId, "了解です").getId();

    CommentTranslationResponse response =
        translationService.translateComment(tenantAId, writerId, commentId, "en");

    assertThat(response.commentId()).isEqualTo(String.valueOf(commentId));
    assertThat(response.sourceVersion()).isZero();
    assertThat(response.translatedContent()).isEqualTo("[en] 了解です");
  }

  @Test
  void rejectsPostOfOtherTenantBeforeCallingTranslator() {
    assertThatThrownBy(() -> translationService.translatePost(tenantBId, writerId, postId, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  void rejectsDeletedPost() {
    postService.delete(tenantAId, writerId, postId, 0L);

    assertThatThrownBy(() -> translationService.translatePost(tenantAId, writerId, postId, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  void rejectsCommentOfDeletedPost() {
    Long commentId = commentService.create(tenantAId, writerId, postId, "了解です").getId();
    postService.delete(tenantAId, writerId, postId, 0L);

    assertThatThrownBy(
            () -> translationService.translateComment(tenantAId, writerId, commentId, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void rejectsUnsupportedLanguage() {
    assertThatThrownBy(() -> translationService.translatePost(tenantAId, writerId, postId, "fr"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.LANGUAGE_UNSUPPORTED);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  void keepsPostWhenTranslationFails() {
    fakeClient.willFail();

    assertThatThrownBy(() -> translationService.translatePost(tenantAId, writerId, postId, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.PROVIDER_UNAVAILABLE);

    assertThat(postService.get(tenantAId, postId).getTitle()).isEqualTo("会議のお知らせ");
    assertThat(postService.get(tenantAId, postId).getVersion()).isZero();
  }

  @Test
  void rejectsNonMemberBeforeCallingTranslator() {
    Long outsiderId = createUser("outsider@example.com");

    assertThatThrownBy(() -> translationService.translatePost(tenantAId, outsiderId, postId, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  void rejectsSixthTranslationWithinAMinute() {
    Long commentId = commentService.create(tenantAId, writerId, postId, "了解です").getId();

    // 投稿とコメントの翻訳を合わせて数える（3 + 2 = 5回までは翻訳できる）
    for (int i = 0; i < 3; i++) {
      translationService.translatePost(tenantAId, writerId, postId, "ko");
    }
    for (int i = 0; i < 2; i++) {
      translationService.translateComment(tenantAId, writerId, commentId, "ko");
    }
    int callsBeforeLimit = fakeClient.getCallCount();

    assertThatThrownBy(() -> translationService.translatePost(tenantAId, writerId, postId, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.RATE_LIMITED);
    // 6回目は翻訳 API を呼ばない
    assertThat(fakeClient.getCallCount()).isEqualTo(callsBeforeLimit);
  }

  @Test
  void checksPermissionBeforeCountingTranslations() {
    Long outsiderId = createUser("outsider@example.com");

    // 権限がない利用者は何回呼んでも 403 で、回数は数えない
    for (int i = 0; i < 6; i++) {
      assertThatThrownBy(
              () -> translationService.translatePost(tenantAId, outsiderId, postId, "ko"))
          .isInstanceOf(BusinessException.class)
          .extracting("errorCode")
          .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    }
    assertThat(redisTemplate.hasKey("trn:rate-limit:" + outsiderId)).isFalse();
  }

  @Test
  void doesNotCountUnsupportedLanguage() {
    Long commentId = commentService.create(tenantAId, writerId, postId, "了解です").getId();

    // 対応していない言語は、投稿・コメントとも何回呼んでも 400 で、回数は数えない
    for (int i = 0; i < 6; i++) {
      assertThatThrownBy(() -> translationService.translatePost(tenantAId, writerId, postId, "fr"))
          .isInstanceOf(BusinessException.class)
          .extracting("errorCode")
          .isEqualTo(TranslationErrorCode.LANGUAGE_UNSUPPORTED);
      assertThatThrownBy(
              () -> translationService.translateComment(tenantAId, writerId, commentId, "fr"))
          .isInstanceOf(BusinessException.class)
          .extracting("errorCode")
          .isEqualTo(TranslationErrorCode.LANGUAGE_UNSUPPORTED);
    }
    assertThat(redisTemplate.hasKey("trn:rate-limit:" + writerId)).isFalse();

    // その後も、対応している言語なら5回とも翻訳できる
    for (int i = 0; i < 5; i++) {
      translationService.translatePost(tenantAId, writerId, postId, "ko");
    }
    assertThat(fakeClient.getCallCount()).isEqualTo(10);
  }

  @Test
  void keepsCountWhenTranslationServiceFails() {
    fakeClient.willFail();

    // 回数を数えた後に翻訳サービスが失敗しても、回数は戻さない
    assertThatThrownBy(() -> translationService.translatePost(tenantAId, writerId, postId, "ko"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.PROVIDER_UNAVAILABLE);
    assertThat(redisTemplate.opsForValue().get("trn:rate-limit:" + writerId)).isEqualTo("1");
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
