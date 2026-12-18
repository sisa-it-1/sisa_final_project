package com.sisa.domain.community.service;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.repository.BoardRepository;
import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.global.error.BusinessException;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 利用者が読める掲示板の一覧を作る。
 *
 * <p>掲示板ごとに READ_BOARD を確認し、使えない店舗掲示板は一覧から除く。1つの確認が失敗しても他に影響しないよう、 このクラスにはトランザクションを付けず、確認は掲示板ごとに
 * BoardService のトランザクションで行う。
 */
@Service
@RequiredArgsConstructor
public class BoardQueryService {

  private final BoardService boardService;
  private final BoardRepository boardRepository;
  private final MembershipAccess membershipAccess;

  /** 読める掲示板の一覧。会社に所属していなければ ORG_MEMBERSHIP_REQUIRED */
  public List<Board> listReadable(Long tenantId, Long userId) {
    membershipAccess.requireTenant(userId, tenantId);
    List<Board> readable = new ArrayList<>();
    for (Board board : boardRepository.findByTenantIdOrderByIdAsc(tenantId)) {
      try {
        readable.add(
            boardService.getAccessibleBoard(
                tenantId, userId, board.getId(), BranchAction.READ_BOARD));
      } catch (BusinessException e) {
        // 所属していない店舗、停止中の店舗の掲示板は一覧に出さない
      }
    }
    return readable;
  }
}
