package com.sisa.domain.community.dto.response;

import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;

/** 掲示板の応答。店舗掲示板の名前は、店舗名が変わっても一致するよう現在の店舗名を使う。 */
public record BoardResponse(String id, BoardScope scope, String branchId, String name) {

  /**
   * Board を応答に変える。
   *
   * @param branchName 店舗の現在の名前。全社掲示板では使わないので null でよい
   */
  public static BoardResponse from(Board board, String branchName) {
    boolean branchBoard = board.getScope() == BoardScope.BRANCH;
    return new BoardResponse(
        String.valueOf(board.getId()),
        board.getScope(),
        branchBoard ? String.valueOf(board.getBranchId()) : null,
        branchBoard && branchName != null ? branchName : board.getName());
  }
}
