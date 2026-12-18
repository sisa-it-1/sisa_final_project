package com.sisa.domain.community.controller;

import com.sisa.domain.community.dto.response.BoardResponse;
import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.service.BoardQueryService;
import com.sisa.domain.community.service.BoardService;
import com.sisa.domain.community.service.CommunityResponseAssembler;
import com.sisa.domain.organization.access.BranchAction;
import com.sisa.global.security.AuthenticatedUser;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 掲示板の API。読める掲示板だけを返す。 */
@RestController
@RequestMapping("/api/boards")
@RequiredArgsConstructor
public class BoardController {

  private final BoardQueryService boardQueryService;
  private final BoardService boardService;
  private final CommunityResponseAssembler assembler;

  /** COM-API-01 掲示板一覧 */
  @GetMapping
  public List<BoardResponse> list(@AuthenticationPrincipal AuthenticatedUser user) {
    return boardQueryService.listReadable(user.requireTenantId(), user.userId()).stream()
        .map(assembler::toBoardResponse)
        .toList();
  }

  /** COM-API-02 掲示板詳細 */
  @GetMapping("/{boardId}")
  public BoardResponse get(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long boardId) {
    Board board =
        boardService.getAccessibleBoard(
            user.requireTenantId(), user.userId(), boardId, BranchAction.READ_BOARD);
    return assembler.toBoardResponse(board);
  }
}
