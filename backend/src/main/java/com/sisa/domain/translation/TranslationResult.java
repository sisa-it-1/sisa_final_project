package com.sisa.domain.translation;

// 번역 결과를 담는 그릇이에요. 번역문과 목표 언어를 함께 돌려줘요.
public record TranslationResult(String translatedText, Language targetLanguage) {}
