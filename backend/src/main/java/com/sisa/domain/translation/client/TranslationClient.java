package com.sisa.domain.translation.client;

import com.sisa.domain.translation.Language;

// 번역기가 지켜야 하는 약속(인터페이스)이에요.
// 실제로 번역하는 방법은 여기 없고, "이런 기능이 있어야 한다"만 적어요.
//
// 이 약속을 지키는 번역기는 두 개를 만들 거예요.
//   - AzureTranslationClient: 진짜 Azure에 요청해요 (실제 실행용)
//   - FakeTranslationClient: 가짜로 번역해요 (테스트용, 키가 필요 없음)
//
// interface: "약속만 적은 파일"이라는 표시예요. class 대신 써요.
public interface TranslationClient {

  // 번역하기
  //   text: 번역할 원문 (예: "本日の引き継ぎです。")
  //   targetLanguage: 바꿀 언어 (예: Language.KO)
  //   돌려주는 값: 번역된 글 (예: "오늘의 인수인계입니다.")
  //
  // 번역에 실패하면 TranslationErrorCode.PROVIDER_UNAVAILABLE 오류를 던져야 해요.
  // 중괄호 { } 안의 내용이 없는 이유: 약속이라 "방법"은 각 번역기가 직접 써요.
  String translate(String text, Language targetLanguage);
}
