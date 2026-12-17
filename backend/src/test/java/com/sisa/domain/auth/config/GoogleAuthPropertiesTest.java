package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Google認証設定のバリデーションテスト")
class GoogleAuthPropertiesTest {
  private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
  private static final Duration TIMEOUT = Duration.ofSeconds(3);
  private static final String CLIENT = "123-example.apps.googleusercontent.com";

  @AfterAll
  static void closeFactory() {
    FACTORY.close();
  }

  @Test
  @DisplayName("無効設定ではClient IDを要求しない")
  void disabledWithoutClientId() {
    assertThat(
            FACTORY.getValidator().validate(new GoogleAuthProperties(false, "", TIMEOUT, TIMEOUT)))
        .isEmpty();
  }

  @Test
  @DisplayName("有効なClient IDを許可する")
  void validClient() {
    assertThat(
            FACTORY
                .getValidator()
                .validate(new GoogleAuthProperties(true, CLIENT, TIMEOUT, TIMEOUT)))
        .isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        " ",
        "example",
        "client.apps.googleusercontent.com.evil.test",
        " client.apps.googleusercontent.com"
      })
  @DisplayName("有効時に不正なClient IDを拒否する")
  void invalidClient(String client) {
    assertThat(
            FACTORY
                .getValidator()
                .validate(new GoogleAuthProperties(true, client, TIMEOUT, TIMEOUT)))
        .isNotEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"PT0S", "PT-1S", "PT0.5S", "PT1.5S", "PT11S"})
  @DisplayName("不正なTimeoutを拒否する")
  void invalidTimeout(String text) {
    Duration timeout = Duration.parse(text);
    assertThat(
            FACTORY
                .getValidator()
                .validate(new GoogleAuthProperties(true, CLIENT, timeout, TIMEOUT)))
        .isNotEmpty();
    assertThat(
            FACTORY
                .getValidator()
                .validate(new GoogleAuthProperties(true, CLIENT, TIMEOUT, timeout)))
        .isNotEmpty();
  }

  @Test
  @DisplayName("必須設定の欠落を拒否する")
  void missingSettings() {
    assertThat(FACTORY.getValidator().validate(new GoogleAuthProperties(null, CLIENT, null, null)))
        .isNotEmpty();
  }
}
