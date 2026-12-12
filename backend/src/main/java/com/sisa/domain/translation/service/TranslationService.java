package com.sisa.domain.translation.service;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.client.TranslationClient;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

// 공통 번역 서비스. 게시판, 업무(3번), 보고(4번)가 번역할 때 부르는 입구예요.
// 하는 일: 언어와 글 확인 → 괜찮으면 번역기(TranslationClient)에 넘기기
//
// @Service
//   Spring에게 "이건 서비스예요. 하나 만들어서 필요한 곳에 넣어 주세요"라고 알려요.
//   그래서 다른 팀원이 직접 new로 만들지 않고 받아서 쓸 수 있어요.
// @RequiredArgsConstructor
//   final인 translationClient를 받는 생성자를 자동으로 만들어요.
//   Spring이 이 생성자로 번역기를 넣어 줘요. (실행할 때는 Azure, 테스트에서는 가짜)
@Service
@RequiredArgsConstructor
public class TranslationService {

  // 한 번에 번역할 수 있는 최대 글자 수. 게시글 본문 최대 길이(10,000자)에 맞췄어요.
  // static final: 바뀌지 않는 상수. 이름은 대문자로 써요(팀 규칙).
  static final int MAX_TEXT_LENGTH = 10_000;

  // 번역기. 약속(인터페이스)만 알고, 진짜인지 가짜인지는 몰라요.
  private final TranslationClient translationClient;

  // 번역하기
  //   text: 번역할 원문
  //   targetLanguage: 화면에서 온 언어 글자 (예: "ko")
  public TranslationResult translate(String text, String targetLanguage) {
    // 1. 언어 확인. 목록에 없으면 여기서 LANGUAGE_UNSUPPORTED 오류 (Azure까지 안 가요)
    Language language = Language.from(targetLanguage);

    // 2. 글 확인. 비어 있거나 너무 길면 TEXT_INVALID 오류
    if (text == null || text.isBlank() || text.length() > MAX_TEXT_LENGTH) {
      throw new BusinessException(TranslationErrorCode.TEXT_INVALID);
    }

    // 3. 확인이 끝나면 번역기에 넘기기
    return translationClient.translate(text, language);
  }
}
