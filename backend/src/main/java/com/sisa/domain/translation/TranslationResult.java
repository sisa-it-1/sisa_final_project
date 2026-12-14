package com.sisa.domain.translation;

/**
 * 翻訳結果。
 *
 * @param translatedText 翻訳された文章
 * @param targetLanguage 翻訳先の言語
 */
public record TranslationResult(String translatedText, Language targetLanguage) {}
