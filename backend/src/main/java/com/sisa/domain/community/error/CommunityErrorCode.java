package com.sisa.domain.community.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** コミュニティ機能のエラーコード。 */
@Getter
@RequiredArgsConstructor
public enum CommunityErrorCode implements ErrorCode {
  NOT_FOUND(HttpStatus.NOT_FOUND, "COM_NOT_FOUND", "対象が見つかりません。");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
