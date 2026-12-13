package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("Refresh Token設定のバリデーションテスト")
class RefreshTokenPropertiesTest {

  private static ValidatorFactory validatorFactory;

  private static Validator validator;

  @BeforeAll
  static void setUp() {

    validatorFactory = Validation.buildDefaultValidatorFactory();

    validator = validatorFactory.getValidator();
  }

  @AfterAll
  static void tearDown() {

    validatorFactory.close();
  }

  @Test
  @DisplayName("デフォルトのRefresh Token有効期限を許可する")
  void acceptsDefaultTtl() {

    RefreshTokenProperties properties = new RefreshTokenProperties(Duration.ofDays(7));

    assertThat(validator.validate(properties)).isEmpty();
  }

  @Test
  @DisplayName("有効期限が未設定の場合は拒否する")
  void rejectsMissingTtl() {

    RefreshTokenProperties properties = new RefreshTokenProperties(null);

    assertViolation(properties, "ttl");
  }

  @ParameterizedTest
  @MethodSource("validTtls")
  @DisplayName("許容範囲内の有効期限を許可する")
  void acceptsValidTtl(Duration ttl) {

    RefreshTokenProperties properties = new RefreshTokenProperties(ttl);

    assertThat(validator.validate(properties)).isEmpty();
  }

  @ParameterizedTest
  @MethodSource("invalidTtls")
  @DisplayName("不正な有効期限を拒否する")
  void rejectsInvalidTtl(Duration ttl) {

    RefreshTokenProperties properties = new RefreshTokenProperties(ttl);

    assertViolation(properties, "ttlValid");
  }

  private static Stream<Duration> validTtls() {

    return Stream.of(
        Duration.ofSeconds(1),
        Duration.ofSeconds(2),
        Duration.ofMinutes(15),
        Duration.ofHours(1),
        Duration.ofDays(1),
        Duration.ofDays(7).minusSeconds(1),
        Duration.ofDays(7));
  }

  private static Stream<Duration> invalidTtls() {

    return Stream.of(
        Duration.ZERO,
        Duration.ofSeconds(-1),
        Duration.ofDays(-1),
        Duration.ofMillis(500),
        Duration.ofMillis(1500),
        Duration.ofDays(7).plusNanos(1),
        Duration.ofDays(7).plusSeconds(1),
        Duration.ofDays(8),
        Duration.ofDays(365));
  }

  private static void assertViolation(RefreshTokenProperties properties, String propertyPath) {

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains(propertyPath);
  }
}
