package com.sisa.domain.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.error.CommunityErrorCode;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.transaction.Transactional;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** BoardService の初期化・取得を実際の MySQL で確認するテスト。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class BoardServiceTest {

  @Autowired private BoardService boardService;
  @Autowired private BoardRepository boardRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  private Long tenantAId;
  private Long tenantBId;
  private Long branchId;

  /** 準備物: A社と B社、A社の新宿店 */
  @BeforeEach
  void setUp() {
    tenantAId = tenantRepository.saveAndFlush(Tenant.create("A社")).getId();
    tenantBId = tenantRepository.saveAndFlush(Tenant.create("B社")).getId();
    branchId = branchRepository.saveAndFlush(Branch.create(tenantAId, "新宿店", null)).getId();
  }

  @Test
  void ensuresTenantBoardOnlyOnce() {
    boardService.ensureTenantBoard(tenantAId);
    boardService.ensureTenantBoard(tenantAId);

    assertThat(boardRepository.count()).isEqualTo(1L);
    Board board =
        boardRepository.findByTenantIdAndScope(tenantAId, BoardScope.TENANT).orElseThrow();
    assertThat(board.getName()).isEqualTo("全社掲示板");
  }

  @Test
  void ensuresBranchBoardOnlyOnceWithBranchName() {
    boardService.ensureBranchBoard(tenantAId, branchId);
    boardService.ensureBranchBoard(tenantAId, branchId);

    assertThat(boardRepository.count()).isEqualTo(1L);
    Board board = boardRepository.findByTenantIdAndBranchId(tenantAId, branchId).orElseThrow();
    assertThat(board.getScope()).isEqualTo(BoardScope.BRANCH);
    assertThat(board.getName()).isEqualTo("新宿店");
  }

  @Test
  void keepsExistingBoardWhenEnsuredAgain() throws InterruptedException {
    boardService.ensureTenantBoard(tenantAId);
    boardService.ensureBranchBoard(tenantAId, branchId);
    List<Map<String, Object>> before = selectBoards(tenantAId);

    // 時刻が変わってから同じ掲示板を再度用意しても、名前・作成日時・更新日時は変わらない
    Thread.sleep(5);
    boardService.ensureTenantBoard(tenantAId);
    boardService.ensureBranchBoard(tenantAId, branchId);

    assertThat(before).hasSize(2);
    assertThat(selectBoards(tenantAId)).isEqualTo(before);
  }

  @Test
  void ensuresBranchBoardForLongestBranchName() {
    String longestName = "店".repeat(100);
    Long longBranchId =
        branchRepository.saveAndFlush(Branch.create(tenantAId, longestName, null)).getId();

    boardService.ensureBranchBoard(tenantAId, longBranchId);

    Board board = boardRepository.findByTenantIdAndBranchId(tenantAId, longBranchId).orElseThrow();
    assertThat(board.getName()).isEqualTo(longestName);
  }

  @Test
  void rejectsBranchBoardForOtherTenantBranch() {
    assertThatThrownBy(() -> boardService.ensureBranchBoard(tenantBId, branchId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void findsBoardOnlyWithinTenant() {
    boardService.ensureTenantBoard(tenantAId);
    Long boardId =
        boardRepository.findByTenantIdAndScope(tenantAId, BoardScope.TENANT).orElseThrow().getId();

    assertThat(boardService.getBoard(tenantAId, boardId).getId()).isEqualTo(boardId);
    assertThatThrownBy(() -> boardService.getBoard(tenantBId, boardId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(CommunityErrorCode.NOT_FOUND);
  }

  @Test
  void tenantMemberCanUseTenantBoard() {
    Long boardId = tenantBoardId();
    Long userId = createUser("member@example.com");
    addTenantMember(tenantAId, userId, "MEMBER");

    Board board =
        boardService.getAccessibleBoard(tenantAId, userId, boardId, BranchAction.WRITE_BOARD);

    assertThat(board.getId()).isEqualTo(boardId);
  }

  @Test
  void outsiderCannotUseTenantBoard() {
    Long boardId = tenantBoardId();
    Long outsiderId = createUser("outsider@example.com");
    addTenantMember(tenantBId, outsiderId, "MEMBER");

    assertThatThrownBy(
            () ->
                boardService.getAccessibleBoard(
                    tenantAId, outsiderId, boardId, BranchAction.READ_BOARD))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  @Test
  void branchStaffCanUseBranchBoard() {
    Long boardId = branchBoardId();
    Long staffId = createUser("staff@example.com");
    Long membershipId = addTenantMember(tenantAId, staffId, "MEMBER");
    addBranchMember(tenantAId, branchId, membershipId, "STAFF");

    Board board =
        boardService.getAccessibleBoard(tenantAId, staffId, boardId, BranchAction.WRITE_BOARD);

    assertThat(board.getBranchId()).isEqualTo(branchId);
  }

  @Test
  void tenantMemberWithoutBranchCannotReadBranchBoard() {
    Long boardId = branchBoardId();
    Long userId = createUser("member@example.com");
    addTenantMember(tenantAId, userId, "MEMBER");

    assertThatThrownBy(
            () ->
                boardService.getAccessibleBoard(
                    tenantAId, userId, boardId, BranchAction.READ_BOARD))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  @Test
  void hqAdminWithoutBranchCannotReadBranchBoard() {
    Long boardId = branchBoardId();
    Long adminId = createUser("admin@example.com");
    addTenantMember(tenantAId, adminId, "HQ_ADMIN");

    assertThatThrownBy(
            () ->
                boardService.getAccessibleBoard(
                    tenantAId, adminId, boardId, BranchAction.READ_BOARD))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  private Long tenantBoardId() {
    boardService.ensureTenantBoard(tenantAId);
    return boardRepository
        .findByTenantIdAndScope(tenantAId, BoardScope.TENANT)
        .orElseThrow()
        .getId();
  }

  private Long branchBoardId() {
    boardService.ensureBranchBoard(tenantAId, branchId);
    return boardRepository.findByTenantIdAndBranchId(tenantAId, branchId).orElseThrow().getId();
  }

  private Long createUser(String email) {
    return userRepository
        .saveAndFlush(User.createVerified(email, "テストユーザー", LocalDateTime.now()))
        .getId();
  }

  /** 会社の所属を SQL で登録し、所属 ID を返す */
  private Long addTenantMember(Long tenantId, Long userId, String role) {
    jdbcTemplate.update(
        "INSERT INTO tenant_memberships"
            + " (tenant_id, user_id, role, joined_at, created_at, updated_at)"
            + " VALUES (?, ?, ?, NOW(6), NOW(6), NOW(6))",
        tenantId,
        userId,
        role);
    return jdbcTemplate.queryForObject(
        "SELECT id FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?",
        Long.class,
        tenantId,
        userId);
  }

  /** 店舗の所属を SQL で登録する */
  private void addBranchMember(Long tenantId, Long branchId, Long tenantMembershipId, String role) {
    jdbcTemplate.update(
        "INSERT INTO branch_memberships"
            + " (tenant_id, branch_id, tenant_membership_id, role,"
            + " assigned_at, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, NOW(6), NOW(6), NOW(6))",
        tenantId,
        branchId,
        tenantMembershipId,
        role);
  }

  private List<Map<String, Object>> selectBoards(Long tenantId) {
    return jdbcTemplate.queryForList(
        "SELECT id, name, created_at, updated_at FROM boards WHERE tenant_id = ? ORDER BY id",
        tenantId);
  }
}
