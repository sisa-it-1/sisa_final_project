package com.sisa.domain.community.controller;

import static com.sisa.domain.community.controller.CommunityCsrfTestSupport.csrfFromEndpoint;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.community.service.BoardService;
import com.sisa.domain.community.service.CommentService;
import com.sisa.domain.community.service.PostService;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.transaction.Transactional;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** コメント API を MockMvc と実際の MySQL で確認するテスト。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class CommentControllerTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private BoardService boardService;
  @Autowired private BoardRepository boardRepository;
  @Autowired private PostService postService;
  @Autowired private CommentService commentService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  private Long tenantId;
  private Long writerId;
  private Long postId;

  /** 準備物: A社、社員「田中」、全社掲示板の投稿1件 */
  @BeforeEach
  void setUp() {
    tenantId = tenantRepository.saveAndFlush(Tenant.create("A社")).getId();
    writerId =
        userRepository
            .saveAndFlush(User.createVerified("writer@example.com", "田中", LocalDateTime.now()))
            .getId();
    addMember(tenantId, writerId);
    boardService.ensureTenantBoard(tenantId);
    Long boardId =
        boardRepository.findByTenantIdAndScope(tenantId, BoardScope.TENANT).orElseThrow().getId();
    postId = postService.create(tenantId, writerId, boardId, "会議のお知らせ", "本文です").getId();
  }

  @Test
  void createsComment() throws Exception {
    mockMvc
        .perform(
            post("/api/posts/{postId}/comments", postId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"了解です\"}"))
        .andExpect(status().isCreated())
        .andExpect(header().exists(HttpHeaders.LOCATION))
        .andExpect(jsonPath("$.postId").value(String.valueOf(postId)))
        .andExpect(jsonPath("$.content").value("了解です"))
        .andExpect(jsonPath("$.author.displayName").value("田中"))
        .andExpect(jsonPath("$.version").value(0));
  }

  @Test
  void rejectsEmptyComment() throws Exception {
    mockMvc
        .perform(
            post("/api/posts/{postId}/comments", postId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\" \"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));
  }

  @Test
  void listsComments() throws Exception {
    createComment("了解です");

    mockMvc
        .perform(get("/api/posts/{postId}/comments", postId).with(loginAsWriter()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].content").value("了解です"))
        .andExpect(jsonPath("$.totalElements").value(1));
  }

  @Test
  void editsComment() throws Exception {
    Long commentId = createComment("了解です");

    mockMvc
        .perform(
            patch("/api/comments/{commentId}", commentId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"了解しました\",\"version\":0}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content").value("了解しました"))
        .andExpect(jsonPath("$.version").value(1));
  }

  @Test
  void rejectsEditWithOldVersion() throws Exception {
    Long commentId = createComment("了解です");
    commentService.edit(tenantId, writerId, commentId, 0L, "1回目の修正");

    mockMvc
        .perform(
            patch("/api/comments/{commentId}", commentId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"古い画面から\",\"version\":0}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("COM_STATE_CONFLICT"));
  }

  @Test
  void deletesComment() throws Exception {
    Long commentId = createComment("消すコメント");

    mockMvc
        .perform(
            delete("/api/comments/{commentId}", commentId)
                .param("version", "0")
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc)))
        .andExpect(status().isNoContent());
  }

  // ===== 準備用の道具 =====

  private RequestPostProcessor loginAsWriter() {
    AuthenticatedUser user =
        new AuthenticatedUser(
            writerId,
            "writer@example.com",
            "田中",
            UserStatus.ACTIVE,
            TenantContext.tenant(tenantId));
    return authentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
  }

  private Long createComment(String content) {
    return commentService.create(tenantId, writerId, postId, content).getId();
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
