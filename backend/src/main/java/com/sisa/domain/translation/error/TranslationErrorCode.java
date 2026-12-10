package com.sisa.domain.translation.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

// 번역 오류 목록. 팀의 공통 오류 형식(ErrorCode)을 그대로 따라요.
// 화면은 code 값을 보고 어떤 안내 문구를 보여줄지 정해요.
//
// @Getter: status, code, message를 꺼내는 getStatus(), getCode(), getMessage()를 자동으로 만들어요.
//          팀장님의 공통 오류 처리기가 이 메서드로 오류 정보를 읽어 가요.
// @RequiredArgsConstructor: 아래 괄호 안의 세 값을 세 칸에 넣는 생성자를 자동으로 만들어요.
// implements ErrorCode: "팀의 오류 규칙을 따르겠다"는 약속이에요.
@Getter
@RequiredArgsConstructor
public enum TranslationErrorCode implements ErrorCode {
  // 지원하지 않는 언어 (예: 프랑스어)
  LANGUAGE_UNSUPPORTED(
      HttpStatus.BAD_REQUEST, "TRN_LANGUAGE_UNSUPPORTED", "Unsupported target language."),

  // 번역할 글이 비어 있거나 너무 길어요
  TEXT_INVALID(HttpStatus.BAD_REQUEST, "TRN_TEXT_INVALID", "Text is empty or too long."),

  // 번역 횟수 제한을 넘었어요
  RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "TRN_RATE_LIMITED", "Translation limit exceeded."),

  // Azure가 응답하지 않거나, 키가 없거나, 시간이 너무 오래 걸렸어요
  PROVIDER_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "TRN_PROVIDER_UNAVAILABLE",
      "Translation service is unavailable.");

  private final HttpStatus status; // HTTP 숫자 (400, 429, 503)
  private final String code; // 화면이 구분하는 이름
  private final String message; // 개발자용 설명
}
