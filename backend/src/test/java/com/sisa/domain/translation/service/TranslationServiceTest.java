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

/** TranslationService のテスト。FakeTranslationClient を使うため、APIキーなしで実行できる。 */
@DisplayName("翻訳サービステスト")
class TranslationServiceTest {

  private FakeTranslationClient fakeClient;
  private TranslationService translationService;

  // テストごとに新しく作成し、テスト同士が影響し合わないようにする
  @BeforeEach
  void setUp() {
    fakeClient = new FakeTranslationClient();
    translationService = new TranslationService(fakeClient);
  }

  @Test
  @DisplayName("正常な入力なら翻訳結果を返す")
  void translateSuccess() {
    TranslationResult result = translationService.translate("こんにちは", "ko");

    assertThat(result.translatedText()).isEqualTo("[ko] こんにちは");
    assertThat(result.targetLanguage()).isEqualTo(Language.KO);
  }

  @Test
  @DisplayName("対応していない言語ならエラーになり、翻訳APIは呼ばれない")
  void unsupportedLanguage() {
    assertThatThrownBy(() -> translationService.translate("hello", "fr"))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.LANGUAGE_UNSUPPORTED);

    // 不正な入力は外部APIを呼ぶ前に止める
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

  @Test
  @DisplayName("文章がnullならエラーになる")
  void nullText() {
    assertThatThrownBy(() -> translationService.translate(null, "ko"))
        .isInstanceOf(BusinessException.class)
        .hasFieldOrPropertyWithValue("errorCode", TranslationErrorCode.TEXT_INVALID);
  }

  @Test
  @DisplayName("1文字の文章なら翻訳できる")
  void singleCharacterText() {
    assertThat(translationService.translate("a", "ko").translatedText()).isEqualTo("[ko] a");
  }
}
