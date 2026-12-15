package com.sisa.domain.community.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** コミュニティ機能のエラーコード。 画面は code の値を見て、表示する案内文を切り替える。 */
@Getter
@RequiredArgsConstructor
public enum CommunityErrorCode implements ErrorCode {

  /** 掲示板・投稿・コメントがない、削除済み、または他社のものの場合 */
  NOT_FOUND(HttpStatus.NOT_FOUND, "COM_NOT_FOUND", "Community resource not found.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
