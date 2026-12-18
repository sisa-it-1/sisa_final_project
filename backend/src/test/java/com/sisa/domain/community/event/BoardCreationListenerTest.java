package com.sisa.domain.community.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.organization.service.BranchService;
import com.sisa.domain.organization.service.TenantService;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 会社・店舗の作成時に掲示板が自動で作られ、失敗時は作成全体が取り消されることを確認するテスト。
 *
 * <p>失敗を再現するため BoardRepository を Spy にしている。Spy の設定は各テストの後に必ず元に戻す（{@link
 * MockReset#AFTER}）。失敗のテストを先に実行し、その後の正常系のテストで掲示板が作られることで、設定が残らないことも確認する。
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BoardCreationListenerTest {

  @Autowired private TenantService tenantService;
  @Autowired private BranchService branchService;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @MockitoSpyBean(reset = MockReset.AFTER)
  private BoardRepository boardRepository;

  @Test
  @Order(3)
  void createsTenantBoardWhenTenantIsCreated() {
    Long userId = createUser();

    Long tenantId = tenantService.create(userId, "A会社").getId();

    assertThat(boardNames(tenantId, "TENANT")).containsExactly("全社掲示板");
  }

  @Test
  @Order(4)
  void createsBranchBoardWhenBranchIsCreated() {
    Long userId = createUser();
    Long tenantId = tenantService.create(userId, "A会社").getId();

    branchService.create(userId, tenantId, "新宿店", null);

    assertThat(boardNames(tenantId, "BRANCH")).containsExactly("新宿店");
  }

  @Test
  @Order(1)
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void rollsBackTenantWhenBoardCreationFails() {
    Long userId = createUser();
    String tenantName = "掲示板失敗-" + UUID.randomUUID();
    try {
      doThrow(new IllegalStateException("board creation failed"))
          .when(boardRepository)
          .insertIfAbsent(any(), any(), any(), any(), any());

      assertThatThrownBy(() -> tenantService.create(userId, tenantName))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("board creation failed");

      assertThat(
              jdbcTemplate.queryForObject(
                  "SELECT COUNT(*) FROM tenants WHERE name = ?", Long.class, tenantName))
          .isZero();
      assertThat(
              jdbcTemplate.queryForObject(
                  "SELECT COUNT(*) FROM tenant_memberships WHERE user_id = ?", Long.class, userId))
          .isZero();
    } finally {
      deleteCommittedData(userId);
    }
  }

  @Test
  @Order(2)
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void rollsBackBranchWhenBoardCreationFails() {
    Long userId = createUser();
    try {
      Long tenantId = tenantService.create(userId, "店舗失敗-" + UUID.randomUUID()).getId();
      doThrow(new IllegalStateException("board creation failed"))
          .when(boardRepository)
          .insertIfAbsent(any(), any(), any(), any(), any());

      assertThatThrownBy(() -> branchService.create(userId, tenantId, "新宿店", null))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("board creation failed");

      assertThat(
              jdbcTemplate.queryForObject(
                  "SELECT COUNT(*) FROM branches WHERE tenant_id = ?", Long.class, tenantId))
          .isZero();
      assertThat(boardNames(tenantId, "BRANCH")).isEmpty();
      assertThat(boardNames(tenantId, "TENANT")).containsExactly("全社掲示板");
    } finally {
      deleteCommittedData(userId);
    }
  }

  // ===== 準備用の道具 =====

  private Long createUser() {
    return userRepository
        .saveAndFlush(
            User.createVerified(
                "board-" + UUID.randomUUID() + "@example.com",
                "テストユーザー",
                LocalDateTime.now(ZoneOffset.UTC)))
        .getId();
  }

  private List<String> boardNames(Long tenantId, String scope) {
    return jdbcTemplate.queryForList(
        "SELECT name FROM boards WHERE tenant_id = ? AND scope = ?", String.class, tenantId, scope);
  }

  /** コミットされたデータを外部キーの順番（子 → 親）で削除する */
  private void deleteCommittedData(Long userId) {
    List<Long> tenantIds =
        jdbcTemplate.queryForList(
            "SELECT tenant_id FROM tenant_memberships WHERE user_id = ?", Long.class, userId);
    for (Long tenantId : tenantIds) {
      jdbcTemplate.update("DELETE FROM boards WHERE tenant_id = ?", tenantId);
      jdbcTemplate.update("DELETE FROM branches WHERE tenant_id = ?", tenantId);
      jdbcTemplate.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenantId);
      jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenantId);
    }
    userRepository.deleteById(userId);
  }
}
