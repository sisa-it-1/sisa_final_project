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

/** 投稿 API を MockMvc と実際の MySQL で確認するテスト。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class PostControllerTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private BoardService boardService;
  @Autowired private BoardRepository boardRepository;
  @Autowired private PostService postService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  private Long tenantId;
  private Long writerId;
  private Long boardId;

  /** 準備物: A社、社員「田中」、全社掲示板 */
  @BeforeEach
  void setUp() {
    tenantId = tenantRepository.saveAndFlush(Tenant.create("A社")).getId();
    writerId =
        userRepository
            .saveAndFlush(User.createVerified("writer@example.com", "田中", LocalDateTime.now()))
            .getId();
    addMember(tenantId, writerId);
    boardService.ensureTenantBoard(tenantId);
    boardId =
        boardRepository.findByTenantIdAndScope(tenantId, BoardScope.TENANT).orElseThrow().getId();
  }

  @Test
  void createsPost() throws Exception {
    mockMvc
        .perform(
            post("/api/boards/{boardId}/posts", boardId)
                .with(loginAs(TenantContext.tenant(tenantId)))
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"会議のお知らせ\",\"content\":\"本文です\"}"))
        .andExpect(status().isCreated())
        .andExpect(header().exists(HttpHeaders.LOCATION))
        .andExpect(jsonPath("$.title").value("会議のお知らせ"))
        .andExpect(jsonPath("$.author.displayName").value("田中"))
        .andExpect(jsonPath("$.commentCount").value(0))
        .andExpect(jsonPath("$.version").value(0));
  }

  @Test
  void rejectsEmptyTitle() throws Exception {
    mockMvc
        .perform(
            post("/api/boards/{boardId}/posts", boardId)
                .with(loginAs(TenantContext.tenant(tenantId)))
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"\",\"content\":\"本文です\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));
  }

  @Test
  void listsPosts() throws Exception {
    createPost("会議のお知らせ");

    mockMvc
        .perform(
            get("/api/boards/{boardId}/posts", boardId)
                .with(loginAs(TenantContext.tenant(tenantId))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].title").value("会議のお知らせ"))
        .andExpect(jsonPath("$.items[0].author.displayName").value("田中"))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20))
        .andExpect(jsonPath("$.totalElements").value(1));
  }

  @Test
  void getsPost() throws Exception {
    Long postId = createPost("会議のお知らせ");

    mockMvc
        .perform(get("/api/posts/{postId}", postId).with(loginAs(TenantContext.tenant(tenantId))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(String.valueOf(postId)))
        .andExpect(jsonPath("$.content").value("本文です"));
  }

  @Test
  void editsPost() throws Exception {
    Long postId = createPost("会議のお知らせ");

    mockMvc
        .perform(
            patch("/api/posts/{postId}", postId)
                .with(loginAs(TenantContext.tenant(tenantId)))
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"会議は10時から\",\"version\":0}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("会議は10時から"))
        .andExpect(jsonPath("$.content").value("本文です"))
        .andExpect(jsonPath("$.version").value(1));
  }

  @Test
  void deletesPost() throws Exception {
    Long postId = createPost("削除する投稿");

    mockMvc
        .perform(
            delete("/api/posts/{postId}", postId)
                .param("version", "0")
                .with(loginAs(TenantContext.tenant(tenantId)))
                .with(csrfFromEndpoint(mockMvc)))
        .andExpect(status().isNoContent());
  }

  @Test
  void rejectsWithoutTenantSelection() throws Exception {
    mockMvc
        .perform(get("/api/boards/{boardId}/posts", boardId).with(loginAs(TenantContext.account())))
        .andExpect(status().isForbidden());
  }

  @Test
  void rejectsWithoutLogin() throws Exception {
    mockMvc
        .perform(get("/api/boards/{boardId}/posts", boardId))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void hidesPostOfOtherTenant() throws Exception {
    Long postId = createPost("会議のお知らせ");
    Long otherTenantId = tenantRepository.saveAndFlush(Tenant.create("B社")).getId();

    mockMvc
        .perform(
            get("/api/posts/{postId}", postId).with(loginAs(TenantContext.tenant(otherTenantId))))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("COM_NOT_FOUND"));
  }

  // ===== 準備用の道具 =====

  /** 田中としてログインした状態にする。context で選択中の会社を決める */
  private RequestPostProcessor loginAs(TenantContext context) {
    AuthenticatedUser user =
        new AuthenticatedUser(writerId, "writer@example.com", "田中", UserStatus.ACTIVE, context);
    return authentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
  }

  private Long createPost(String title) {
    return postService.create(tenantId, writerId, boardId, title, "本文です").getId();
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
