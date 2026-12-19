package com.sisa.domain.community.controller;

import static com.sisa.domain.community.controller.CommunityCsrfTestSupport.csrfFromEndpoint;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.community.service.BoardService;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.repository.BranchRepository;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 掲示板 API を MockMvc と実際の MySQL で確認するテスト。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class BoardControllerTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private BoardService boardService;
  @Autowired private BoardRepository boardRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  private Long tenantId;
  private Long staffId;
  private Long shinjukuBoardId;
  private Long shibuyaBoardId;

  /** 準備物: A社、新宿店と渋谷店、各掲示板、新宿店の STAFF 1名 */
  @BeforeEach
  void setUp() {
    tenantId = tenantRepository.saveAndFlush(Tenant.create("A社")).getId();
    Long shinjukuId = branchRepository.saveAndFlush(Branch.create(tenantId, "新宿店", null)).getId();
    Long shibuyaId = branchRepository.saveAndFlush(Branch.create(tenantId, "渋谷店", null)).getId();

    boardService.ensureTenantBoard(tenantId);
    boardService.ensureBranchBoard(tenantId, shinjukuId);
    boardService.ensureBranchBoard(tenantId, shibuyaId);
    shinjukuBoardId =
        boardRepository.findByTenantIdAndBranchId(tenantId, shinjukuId).orElseThrow().getId();
    shibuyaBoardId =
        boardRepository.findByTenantIdAndBranchId(tenantId, shibuyaId).orElseThrow().getId();

    staffId =
        userRepository
            .saveAndFlush(User.createVerified("staff@example.com", "田中", LocalDateTime.now()))
            .getId();
    Long membershipId = addTenantMember(tenantId, staffId);
    addBranchMember(tenantId, shinjukuId, membershipId);
  }

  @Test
  void listsOnlyReadableBoards() throws Exception {
    mockMvc
        .perform(get("/api/boards").with(loginAsStaff()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].scope").value(BoardScope.TENANT.name()))
        .andExpect(jsonPath("$[0].name").value("全社掲示板"))
        .andExpect(jsonPath("$[1].scope").value(BoardScope.BRANCH.name()))
        .andExpect(jsonPath("$[1].name").value("新宿店"));
  }

  @Test
  void getsOwnBranchBoard() throws Exception {
    mockMvc
        .perform(get("/api/boards/{boardId}", shinjukuBoardId).with(loginAsStaff()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(String.valueOf(shinjukuBoardId)))
        .andExpect(jsonPath("$.name").value("新宿店"));
  }

  @Test
  void rejectsOtherBranchBoard() throws Exception {
    mockMvc
        .perform(get("/api/boards/{boardId}", shibuyaBoardId).with(loginAsStaff()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_MEMBERSHIP_REQUIRED"));
  }

  @Test
  void rejectsPostToOtherBranchBoard() throws Exception {
    mockMvc
        .perform(
            post("/api/boards/{boardId}/posts", shibuyaBoardId)
                .with(loginAsStaff())
                .with(csrfFromEndpoint(mockMvc))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"題名\",\"content\":\"本文\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_MEMBERSHIP_REQUIRED"));
  }

  // ===== 準備用の道具 =====

  private RequestPostProcessor loginAsStaff() {
    AuthenticatedUser user =
        new AuthenticatedUser(
            staffId, "staff@example.com", "田中", UserStatus.ACTIVE, TenantContext.tenant(tenantId));
    return authentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
  }

  /** 会社の所属を SQL で登録し、所属 ID を返す */
  private Long addTenantMember(Long tenantId, Long userId) {
    jdbcTemplate.update(
        "INSERT INTO tenant_memberships"
            + " (tenant_id, user_id, role, joined_at, created_at, updated_at)"
            + " VALUES (?, ?, 'MEMBER', NOW(6), NOW(6), NOW(6))",
        tenantId,
        userId);
    return jdbcTemplate.queryForObject(
        "SELECT id FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?",
        Long.class,
        tenantId,
        userId);
  }

  /** 店舗の所属を STAFF として SQL で登録する */
  private void addBranchMember(Long tenantId, Long branchId, Long tenantMembershipId) {
    jdbcTemplate.update(
        "INSERT INTO branch_memberships"
            + " (tenant_id, branch_id, tenant_membership_id, role,"
            + " assigned_at, created_at, updated_at)"
            + " VALUES (?, ?, ?, 'STAFF', NOW(6), NOW(6), NOW(6))",
        tenantId,
        branchId,
        tenantMembershipId);
  }
}
