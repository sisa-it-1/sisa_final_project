package com.sisa.domain.translation;

import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import java.util.Arrays;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

// 번역할 수 있는 언어 목록. 3개 사용.
@Getter
@RequiredArgsConstructor
public enum Language {
  JA("ja"), // 일본어
  KO("ko"), // 한국어
  EN("en"); // 영어

  // Azure에 보내는 언어 이름
  private final String code;

  // 화면에서 온 "ko" 같은 글자를 Language로 바꿔요.
  // 목록에 없는 언어(예: "fr")가 오면 400 오류를 내요.
  public static Language from(String code) {
    return Arrays.stream(values())
        .filter(language -> language.code.equalsIgnoreCase(code))
        .findFirst()
        .orElseThrow(() -> new BusinessException(TranslationErrorCode.LANGUAGE_UNSUPPORTED));
  }
}
