package com.sisa.domain.translation.service;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.client.TranslationClient;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 共通翻訳サービス。 掲示板・業務・報告の各機能から呼び出して使う。 */
@Service
@RequiredArgsConstructor
public class TranslationService {

  /** 一度に翻訳できる最大文字数(投稿本文の最大長に合わせる) */
  static final int MAX_TEXT_LENGTH = 10_000;

  private final TranslationClient translationClient;

  /**
   * 文章を指定した言語に翻訳する。
   *
   * @param text 翻訳する文章(1〜10,000文字)
   * @param targetLanguage 翻訳先の言語コード("ko"、"ja"、"en")
   * @return 翻訳文と翻訳先の言語
   * @throws BusinessException 言語または文字数が不正な場合、翻訳に失敗した場合
   */
  public TranslationResult translate(String text, String targetLanguage) {
    // 外部APIを呼ぶ前に、言語と文字数をチェックする
    Language language = Language.from(targetLanguage);

    if (text == null || text.isBlank() || text.length() > MAX_TEXT_LENGTH) {
      throw new BusinessException(TranslationErrorCode.TEXT_INVALID);
    }

    return translationClient.translate(text, language);
  }
}
