package com.sisa.domain.community.controller;

import static com.sisa.domain.community.controller.CommunityCsrfTestSupport.csrfFromEndpoint;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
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
import com.sisa.domain.translation.client.FakeTranslationClient;
import com.sisa.domain.translation.client.TranslationClient;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 翻訳 API を MockMvc で確認するテスト。Azure の代わりに FakeTranslationClient を使う。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({
  TestcontainersConfiguration.class,
  CommunityTranslationControllerTest.FakeTranslatorConfig.class
})
@Transactional
class CommunityTranslationControllerTest {

  /** 本物の Azure クライアントの代わりに、偽の翻訳クライアントを優先して使う */
  @TestConfiguration
  static class FakeTranslatorConfig {

    @Bean
    @Primary
    TranslationClient fakeTranslationClient() {
      return new FakeTranslationClient();
    }
  }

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
  void translatesPost() throws Exception {
    mockMvc
        .perform(
            post("/api/posts/{postId}/translations", postId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.postId").value(String.valueOf(postId)))
        .andExpect(jsonPath("$.targetLanguage").value("ko"))
        .andExpect(jsonPath("$.translatedTitle").value("[ko] 会議のお知らせ"))
        .andExpect(jsonPath("$.translatedContent").value("[ko] 本文です"));
  }

  @Test
  void translatesComment() throws Exception {
    Long commentId = commentService.create(tenantId, writerId, postId, "了解です").getId();

    mockMvc
        .perform(
            post("/api/comments/{commentId}/translations", commentId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"en\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.commentId").value(String.valueOf(commentId)))
        .andExpect(jsonPath("$.translatedContent").value("[en] 了解です"));
  }

  @Test
  void rejectsMissingLanguage() throws Exception {
    mockMvc
        .perform(
            post("/api/posts/{postId}/translations", postId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));
  }

  @Test
  void rejectsUnsupportedLanguage() throws Exception {
    mockMvc
        .perform(
            post("/api/posts/{postId}/translations", postId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"fr\"}"))
        .andExpect(jsonPath("$.code").value("TRN_LANGUAGE_UNSUPPORTED"));
  }

  @Test
  void rejectsSixthTranslationWithTooManyRequests() throws Exception {
    for (int i = 0; i < 5; i++) {
      mockMvc
          .perform(
              post("/api/posts/{postId}/translations", postId)
                  .with(loginAsWriter())
                  .with(csrfFromEndpoint(mockMvc))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"targetLanguage\":\"ko\"}"))
          .andExpect(status().isOk());
    }

    mockMvc
        .perform(
            post("/api/posts/{postId}/translations", postId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("TRN_RATE_LIMITED"))
        .andExpect(header().doesNotExist("Retry-After"));
  }

  @Test
  void doesNotCountUnsupportedLanguage() throws Exception {
    // 対応していない言語を6回送っても 400 で、その後の正しい翻訳は制限されない
    for (int i = 0; i < 6; i++) {
      mockMvc
          .perform(
              post("/api/posts/{postId}/translations", postId)
                  .with(loginAsWriter())
                  .with(csrfFromEndpoint(mockMvc))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"targetLanguage\":\"fr\"}"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("TRN_LANGUAGE_UNSUPPORTED"));
    }

    mockMvc
        .perform(
            post("/api/posts/{postId}/translations", postId)
                .with(loginAsWriter())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isOk());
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
