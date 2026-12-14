package com.sisa.domain.translation;

import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import java.util.Arrays;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 翻訳に対応している言語。 画面・APIから受け取った言語コード("ko"、"ja"、"en")をこの enum に変換して使う。 */
@Getter
@RequiredArgsConstructor
public enum Language {
  JA("ja"),
  KO("ko"),
  EN("en");

  /** Azure Translator に渡す言語コード */
  private final String code;

  /**
   * 言語コードを Language に変換する。大文字・小文字は区別しない。
   *
   * @param code 言語コード("ko"、"ja"、"en")
   * @return 対応する Language
   * @throws BusinessException 対応していない言語、または null の場合(LANGUAGE_UNSUPPORTED)
   */
  public static Language from(String code) {
    return Arrays.stream(values())
        .filter(language -> language.code.equalsIgnoreCase(code))
        .findFirst()
        .orElseThrow(() -> new BusinessException(TranslationErrorCode.LANGUAGE_UNSUPPORTED));
  }
}
