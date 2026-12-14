package com.sisa.domain.translation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Language.from() が言語コードを正しく変換できるかを確認するテスト。 */
@DisplayName("翻訳対象言語テスト")
class LanguageTest {

  @Test
  @DisplayName("ko を指定すると韓国語に変換される")
  void convertsKoToKorean() {
    assertThat(Language.from("ko")).isEqualTo(Language.KO);
  }

  @Test
  @DisplayName("大文字で指定しても変換される")
  void ignoresUpperCase() {
    assertThat(Language.from("JA")).isEqualTo(Language.JA);
  }

  @Test
  @DisplayName("en を指定すると英語に変換される")
  void convertsEnToEnglish() {
    assertThat(Language.from("en")).isEqualTo(Language.EN);
  }

  @Test
  @DisplayName("対応していない言語はエラーになる")
  void rejectsUnsupportedLanguage() {
    assertThatThrownBy(() -> Language.from("fr"))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(TranslationErrorCode.LANGUAGE_UNSUPPORTED);
  }

  @Test
  @DisplayName("言語が空の場合はエラーになる")
  void rejectsNull() {
    assertThatThrownBy(() -> Language.from(null)).isInstanceOf(BusinessException.class);
  }
}
