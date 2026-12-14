package com.sisa.domain.translation.client;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;

/**
 * 外部の翻訳サービスを呼び出すクライアントの共通インターフェース。 本番では AzureTranslationClient、テストでは FakeTranslationClient が実装する。
 */
public interface TranslationClient {

  /**
   * 文章を翻訳する。
   *
   * @param text 翻訳する文章(TranslationService でチェック済みの値)
   * @param targetLanguage 翻訳先の言語
   * @return 翻訳結果
   * @throws com.sisa.global.error.BusinessException 翻訳サービスの呼び出しに失敗した場合
   */
  TranslationResult translate(String text, Language targetLanguage);
}
