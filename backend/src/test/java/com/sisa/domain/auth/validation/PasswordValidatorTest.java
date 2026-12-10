package com.sisa.domain.auth.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("パスワードバリデーションテスト")
class PasswordValidatorTest {

  private final PasswordValidator validator = new PasswordValidator();

  @Test
  @DisplayName("8文字のパスワードは有効である")
  void acceptsMinimumLengthPassword() {
    assertThat(validator.isValid("abcdefgh", null)).isTrue();
  }

  @Test
  @DisplayName("8文字未満のパスワードは無効である")
  void rejectsShortPassword() {
    assertThat(validator.isValid("abcdefg", null)).isFalse();
  }

  @Test
  @DisplayName("UTF-8で72バイトのパスワードは有効である")
  void acceptsMaximumByteLength() {
    String password = "a".repeat(72);

    assertThat(validator.isValid(password, null)).isTrue();
  }

  @Test
  @DisplayName("UTF-8で72バイトを超えるパスワードは無効である")
  void rejectsPasswordExceedingMaximumByteLength() {
    String password = "a".repeat(73);

    assertThat(validator.isValid(password, null)).isFalse();
  }

  @Test
  @DisplayName("日本語を含む72バイトのパスワードは有効である")
  void acceptsMultibytePassword() {
    String password = "あ".repeat(24);

    assertThat(validator.isValid(password, null)).isTrue();
  }

  @Test
  @DisplayName("マルチバイト文字で72バイトを超える場合は無効である")
  void rejectsOversizedMultibytePassword() {
    String password = "あ".repeat(25);

    assertThat(validator.isValid(password, null)).isFalse();
  }

  @Test
  @DisplayName("Unicodeコードポイントに基づいて文字数を検証する")
  void countsUnicodeCodePointsCorrectly() {
    String shortPassword = "😀".repeat(7);
    String validPassword = "😀".repeat(8);

    assertThat(validator.isValid(shortPassword, null)).isFalse();

    assertThat(validator.isValid(validPassword, null)).isTrue();
  }

  @Test
  @DisplayName("空白のみのパスワードは無効である")
  void rejectsBlankPassword() {
    assertThat(validator.isValid("        ", null)).isFalse();

    assertThat(validator.isValid("", null)).isFalse();
  }

  @Test
  @DisplayName("NULL文字を含むパスワードは無効である")
  void rejectsNullCharacter() {
    String password = "Password123!" + '\0';

    assertThat(validator.isValid(password, null)).isFalse();
  }

  @Test
  @DisplayName("不正なUnicode文字を含むパスワードは無効である")
  void rejectsInvalidUnicode() {
    String password = "Password123!" + (char) 0xD800;

    assertThat(validator.isValid(password, null)).isFalse();
  }

  @Test
  @DisplayName("nullの必須入力検証はNotBlankに委ねる")
  void delegatesNullValidationToNotBlank() {
    assertThat(validator.isValid(null, null)).isTrue();
  }
}
