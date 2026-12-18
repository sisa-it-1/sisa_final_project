package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Google Challenge設定の検証テスト")
class GoogleChallengePropertiesTest {

  private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();

  @AfterAll
  static void closeFactory() {

    FACTORY.close();
  }

  @ParameterizedTest
  @ValueSource(strings = {"PT1S", "PT1M", "PT5M"})
  @DisplayName("許容範囲のTTLを受け付ける")
  void valid(String ttl) {

    GoogleChallengeProperties properties = new GoogleChallengeProperties(Duration.parse(ttl));

    assertThat(FACTORY.getValidator().validate(properties)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"PT0S", "PT-1S", "PT0.5S", "PT1.5S", "PT301S"})
  @DisplayName("不正なTTLを拒否する")
  void invalid(String ttl) {

    GoogleChallengeProperties properties = new GoogleChallengeProperties(Duration.parse(ttl));

    assertThat(FACTORY.getValidator().validate(properties)).isNotEmpty();
  }

  @Test
  @DisplayName("TTLの欠落を拒否する")
  void missing() {

    GoogleChallengeProperties properties = new GoogleChallengeProperties(null);

    assertThat(FACTORY.getValidator().validate(properties)).isNotEmpty();
  }
}
