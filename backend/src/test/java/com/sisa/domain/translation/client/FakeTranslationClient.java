package com.sisa.domain.translation.client;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.error.TranslationErrorCode;
// 빨간 줄이 나오면 BusinessException 위에서 Alt+Enter → Import class를 누르세요
import com.sisa.global.error.BusinessException;

// 테스트 전용 가짜 번역기예요. 진짜 Azure를 부르지 않고 정해진 결과를 돌려줘요.
public class FakeTranslationClient implements TranslationClient {

  // true면 번역 서비스가 고장 난 상황을 흉내 내요
  private boolean failing = false;

  // 번역기가 몇 번 불렸는지 세요. 잘못된 입력이면 0번이어야 해요.
  private int callCount = 0;

  // 다음 호출부터 실패하도록 바꿔요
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
    // 예: "[ko] こんにちは" 처럼 언어 코드를 붙여서 돌려줘요
    return new TranslationResult("[" + targetLanguage.getCode() + "] " + text, targetLanguage);
  }
}
