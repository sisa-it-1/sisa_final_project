package com.sisa.domain.translation.client;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;

// 번역기의 약속이에요. 실제는 Azure, 테스트는 Fake가 이 약속을 지켜요.
public interface TranslationClient {
  TranslationResult translate(String text, Language targetLanguage);
}
