package com.sisa.domain.community.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.error.CommunityErrorCode;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 同じ version での同時修正を、2つのスレッドで再現するテスト。
 *
 * <p>スレッド間でデータを共有するため @Transactional を付けない。作ったデータは @AfterEach で削除する。
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class CommunityConcurrencyTest {

  private static final String SUCCESS = "SUCCESS";

  @Autowired private PostService postService;
  @Autowired private CommentService commentService;
  @Autowired private BoardService boardService;
  @Autowired private BoardRepository boardRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  private Long tenantId;
  private Long writerId;
  private Long postId;

  /** 準備物: 会社1つ、社員1名、全社掲示板の投稿1件（すべてコミットされる） */
  @BeforeEach
  void setUp() {
    tenantId = tenantRepository.saveAndFlush(Tenant.create("同時修正テスト社")).getId();
    writerId =
        userRepository
            .saveAndFlush(
                User.createVerified(
                    "concurrency-" + UUID.randomUUID() + "@example.com",
                    "テストユーザー",
                    LocalDateTime.now()))
            .getId();
    jdbcTemplate.update(
        "INSERT INTO tenant_memberships"
            + " (tenant_id, user_id, role, joined_at, created_at, updated_at)"
            + " VALUES (?, ?, 'MEMBER', NOW(6), NOW(6), NOW(6))",
        tenantId,
        writerId);
    boardService.ensureTenantBoard(tenantId);
    Long boardId =
        boardRepository.findByTenantIdAndScope(tenantId, BoardScope.TENANT).orElseThrow().getId();
    postId = postService.create(tenantId, writerId, boardId, "元のタイトル", "本文です").getId();
  }

  /** 外部キーの順番（子 → 親）で削除する */
  @AfterEach
  void tearDown() {
    jdbcTemplate.update("DELETE FROM comments WHERE tenant_id = ?", tenantId);
    jdbcTemplate.update("DELETE FROM posts WHERE tenant_id = ?", tenantId);
    jdbcTemplate.update("DELETE FROM boards WHERE tenant_id = ?", tenantId);
    jdbcTemplate.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenantId);
    jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenantId);
    jdbcTemplate.update("DELETE FROM users WHERE id = ?", writerId);
  }

  @Test
  void onlyOneOfConcurrentPostEditsSucceeds() throws Exception {
    List<Object> results =
        runTogether(
            () -> postService.edit(tenantId, writerId, postId, 0L, "Aさんの修正", null),
            () -> postService.edit(tenantId, writerId, postId, 0L, "Bさんの修正", null));

    assertThat(results).containsExactlyInAnyOrder(SUCCESS, CommunityErrorCode.STATE_CONFLICT);
    assertThat(postService.get(tenantId, postId).getVersion()).isEqualTo(1L);
  }

  @Test
  void onlyOneOfConcurrentCommentEditsSucceeds() throws Exception {
    Long commentId = commentService.create(tenantId, writerId, postId, "元のコメント").getId();

    List<Object> results =
        runTogether(
            () -> commentService.edit(tenantId, writerId, commentId, 0L, "Aさんの修正"),
            () -> commentService.edit(tenantId, writerId, commentId, 0L, "Bさんの修正"));

    assertThat(results).containsExactlyInAnyOrder(SUCCESS, CommunityErrorCode.STATE_CONFLICT);
    Integer version =
        jdbcTemplate.queryForObject(
            "SELECT version FROM comments WHERE id = ?", Integer.class, commentId);
    assertThat(version).isEqualTo(1);
  }

  @Test
  void onlyOneOfConcurrentPostEditAndDeleteSucceeds() throws Exception {
    List<Object> results =
        runTogether(
            () -> postService.edit(tenantId, writerId, postId, 0L, "修正", null),
            () -> {
              postService.delete(tenantId, writerId, postId, 0L);
              return null;
            });

    // 先に終わった方だけが成功し、もう一方は 409（version 違い）または 404（削除済み）になる
    assertThat(results).filteredOn(SUCCESS::equals).hasSize(1);
    assertThat(results)
        .filteredOn(result -> !SUCCESS.equals(result))
        .singleElement()
        .isIn(CommunityErrorCode.STATE_CONFLICT, CommunityErrorCode.NOT_FOUND);
  }

  /** 2つの処理を同時に開始し、それぞれの結果を返す。成功なら SUCCESS、失敗ならエラーコード。 */
  private List<Object> runTogether(Callable<?> first, Callable<?> second) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<Object>> futures = new ArrayList<>();
      for (Callable<?> task : List.of(first, second)) {
        futures.add(
            pool.submit(
                () -> {
                  ready.countDown();
                  start.await();
                  try {
                    task.call();
                    return SUCCESS;
                  } catch (BusinessException e) {
                    return e.getErrorCode();
                  }
                }));
      }
      ready.await();
      start.countDown();
      List<Object> results = new ArrayList<>();
      for (Future<Object> future : futures) {
        results.add(future.get(10, TimeUnit.SECONDS));
      }
      return results;
    } finally {
      pool.shutdownNow();
    }
  }
}
