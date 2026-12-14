package com.sisa.domain.translation.client;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;

/** テスト用の偽翻訳クライアント。 実際のAzureは呼び出さず、「[言語コード] 原文」の形で結果を返す。 */
public class FakeTranslationClient implements TranslationClient {

  /** true の場合、翻訳サービスの障害を再現する */
  private boolean failing = false;

  /** translate() が呼ばれた回数。入力チェックで止まった場合は 0 になる */
  private int callCount = 0;

  /** 次の呼び出しから翻訳が失敗するように設定する */
  public void willFail() {
    this.failing = true;
  }

  public int getCallCount() {
    return callCount;
  }

  @Override
  public TranslationResult translate(String text, Language targetLanguage) {
    callCount++;
    if (failing) {
      throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
    }
    // 例: "[ko] こんにちは"
    return new TranslationResult("[" + targetLanguage.getCode() + "] " + text, targetLanguage);
  }
}
