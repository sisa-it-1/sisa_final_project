package com.sisa.domain.community.service;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.error.CommunityErrorCode;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 掲示板の初期化と取得。会社全体と店舗ごとに掲示板は1つだけ。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BoardService {

  private static final String TENANT_BOARD_NAME = "全社掲示板";
  private static final String BRANCH_BOARD_SUFFIX = "掲示板";

  private final BoardRepository boardRepository;
  private final BranchRepository branchRepository;

  /** 会社全体の掲示板を用意する。既にあれば何もしない */
  @Transactional
  public void ensureTenantBoard(Long tenantId) {
    if (boardRepository.findByTenantIdAndScope(tenantId, BoardScope.TENANT).isPresent()) {
      return;
    }
    boardRepository.save(Board.createTenantBoard(tenantId, TENANT_BOARD_NAME));
  }

  /** 店舗の掲示板を用意する。既にあれば何もしない。名前は「店舗名 + 掲示板」 */
  @Transactional
  public void ensureBranchBoard(Long tenantId, Long branchId) {
    if (boardRepository.findByTenantIdAndBranchId(tenantId, branchId).isPresent()) {
      return;
    }
    Branch branch =
        branchRepository
            .findByTenantIdAndId(tenantId, branchId)
            .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
    boardRepository.save(
        Board.createBranchBoard(tenantId, branchId, branch.getName() + BRANCH_BOARD_SUFFIX));
  }

  /** 会社内の掲示板を ID で取得する。他社の掲示板は見つからない扱い */
  public Board getBoard(Long tenantId, Long boardId) {
    return boardRepository
        .findByTenantIdAndId(tenantId, boardId)
        .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
  }
}
