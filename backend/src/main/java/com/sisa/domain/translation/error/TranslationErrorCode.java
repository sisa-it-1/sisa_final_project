package com.sisa.domain.translation.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** 翻訳機能のエラーコード。 画面は code の値を見て、表示する案内文を切り替える。 */
@Getter
@RequiredArgsConstructor
public enum TranslationErrorCode implements ErrorCode {

  /** 対応していない言語が指定された場合 */
  LANGUAGE_UNSUPPORTED(
      HttpStatus.BAD_REQUEST, "TRN_LANGUAGE_UNSUPPORTED", "Unsupported target language."),

  /** 翻訳する文章が空、または上限(10,000文字)を超える場合 */
  TEXT_INVALID(HttpStatus.BAD_REQUEST, "TRN_TEXT_INVALID", "Text is empty or too long."),

  /** 翻訳の呼び出し回数の上限を超えた場合(HTTP 429)。利用者ごとの上限(分あたり5回)と、Azure の上限の両方で使う。 時間をおけば再試行できる */
  RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "TRN_RATE_LIMITED", "Translation limit exceeded."),

  /** Redis の障害などで呼び出し回数を確認できない場合。確認できないときは翻訳しない(Fail-Closed) */
  RATE_LIMIT_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "TRN_RATE_LIMIT_UNAVAILABLE",
      "Translation limit check is unavailable."),

  /** キー未設定、タイムアウト、Azure の障害などで翻訳サービスを利用できない場合 */
  PROVIDER_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "TRN_PROVIDER_UNAVAILABLE",
      "Translation service is unavailable.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
