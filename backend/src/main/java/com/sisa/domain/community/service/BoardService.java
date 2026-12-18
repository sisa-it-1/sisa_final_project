package com.sisa.domain.community.service;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.error.CommunityErrorCode;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 掲示板の初期化と取得。会社全体と店舗ごとに掲示板は1つだけ。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BoardService {

  private static final String TENANT_BOARD_NAME = "全社掲示板";

  private final BoardRepository boardRepository;
  private final BranchRepository branchRepository;
  private final MembershipAccess membershipAccess;

  /**
   * 会社全体の掲示板を用意する。既にあれば何もしない。
   *
   * <p>同時に呼ばれても1件だけ作られ、例外にならない（{@link BoardRepository#insertIfAbsent}）。
   */
  @Transactional
  public void ensureTenantBoard(Long tenantId) {
    insertIfAbsent(Board.createTenantBoard(tenantId, TENANT_BOARD_NAME));
  }

  /**
   * 店舗の掲示板を用意する。既にあれば何もしない。同時に呼ばれても1件だけ作られる。
   *
   * <p>掲示板の名前は店舗名をそのまま使う。店舗名も掲示板名も最大100文字のため、文字を足すと入りきらない。
   */
  @Transactional
  public void ensureBranchBoard(Long tenantId, Long branchId) {
    Branch branch =
        branchRepository
            .findByTenantIdAndId(tenantId, branchId)
            .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
    insertIfAbsent(Board.createBranchBoard(tenantId, branchId, branch.getName()));
  }

  /** 会社内の掲示板を ID で取得する。他社の掲示板は見つからない扱い */
  public Board getBoard(Long tenantId, Long boardId) {
    return boardRepository
        .findByTenantIdAndId(tenantId, boardId)
        .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
  }

  /**
   * 掲示板を取得し、利用者がその掲示板を使えるか確認する。
   *
   * <p>全社掲示板は会社の所属だけを確認し、店舗掲示板は店舗の所属と操作権限まで確認する。
   */
  public Board getAccessibleBoard(Long tenantId, Long userId, Long boardId, BranchAction action) {
    Board board = getBoard(tenantId, boardId);
    if (board.getScope() == BoardScope.TENANT) {
      membershipAccess.requireTenant(userId, tenantId);
    } else {
      membershipAccess.requireBranch(userId, tenantId, board.getBranchId(), action);
    }
    return board;
  }

  /** Board の生成ルール（名前の長さなど）を通したうえで、なければ作る */
  private void insertIfAbsent(Board board) {
    boardRepository.insertIfAbsent(
        board.getTenantId(),
        board.getBranchId(),
        board.getScope().name(),
        board.getName(),
        LocalDateTime.now(ZoneOffset.UTC));
  }
}
