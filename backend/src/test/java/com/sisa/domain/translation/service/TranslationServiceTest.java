package com.sisa.domain.translation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.client.FakeTranslationClient;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("翻訳サービステスト")
class TranslationServiceTest {

  private FakeTranslationClient fakeClient;
  private TranslationService translationService;

  // 테스트마다 새 가짜 번역기와 서비스를 만들어서 서로 영향을 주지 않게 해요
  @BeforeEach
  void setUp() {
    fakeClient = new FakeTranslationClient();
    translationService = new TranslationService(fakeClient);
  }

  @Test
  @DisplayName("正常な入力なら翻訳結果を返す")
  void translateSuccess() {
    TranslationResult result = translationService.translate("こんにちは", "ko");

    // 번역문과 언어가 둘 다 맞는지 확인해요
    assertThat(result.translatedText()).isEqualTo("[ko] こんにちは");
    assertThat(result.targetLanguage()).isEqualTo(Language.KO);
  }

  @Test
  @DisplayName("対応していない言語ならエラーになり、翻訳APIは呼ばれない")
  void unsupportedLanguage() {
    assertThatThrownBy(() -> translationService.translate("hello", "fr"))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.LANGUAGE_UNSUPPORTED);

    // 잘못된 입력은 Azure까지 가기 전에 막아야 해요 (돈과 시간 절약)
    assertThat(fakeClient.getCallCount()).isZero();
  }

  @Test
  @DisplayName("空の文字列ならエラーになる")
  void blankText() {
    assertThatThrownBy(() -> translationService.translate("   ", "ko"))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.TEXT_INVALID);
  }

  @Test
  @DisplayName("上限を超える文字数ならエラーになる")
  void tooLongText() {
    String text = "a".repeat(TranslationService.MAX_TEXT_LENGTH + 1);

    assertThatThrownBy(() -> translationService.translate(text, "ko"))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.TEXT_INVALID);
  }

  @Test
  @DisplayName("ちょうど上限の文字数なら翻訳できる")
  void maxLengthText() {
    String text = "a".repeat(TranslationService.MAX_TEXT_LENGTH);

    assertThat(translationService.translate(text, "ko").translatedText()).startsWith("[ko] ");
  }

  @Test
  @DisplayName("翻訳サービスが失敗したらエラーを返す")
  void providerFailure() {
    fakeClient.willFail();

    assertThatThrownBy(() -> translationService.translate("hello", "ja"))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.PROVIDER_UNAVAILABLE);
  }
}
