package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("メール認証設定のバリデーションテスト")
class EmailVerificationPropertiesTest {

  private static final Duration TTL = Duration.ofMinutes(5);
  private static final int MAX_ATTEMPTS = 5;
  private static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
  private static final Duration RESEND_WINDOW = Duration.ofHours(1);
  private static final int MAX_RESENDS = 3;

  private static final String SECRET = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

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
  @DisplayName("正常なメール認証設定は許可される")
  void acceptsValidProperties() {
    EmailVerificationProperties properties = createProperties();

    assertThat(validator.validate(properties)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("不正な認証コード有効期限は拒否される")
  void rejectsInvalidTtl(long seconds) {
    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            Duration.ofSeconds(seconds),
            MAX_ATTEMPTS,
            SECRET,
            RESEND_COOLDOWN,
            RESEND_WINDOW,
            MAX_RESENDS);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("ttlValid");
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("不正な再発行間隔は拒否される")
  void rejectsInvalidResendCooldown(long seconds) {
    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            TTL, MAX_ATTEMPTS, SECRET, Duration.ofSeconds(seconds), RESEND_WINDOW, MAX_RESENDS);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("resendCooldownValid");
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("不正な再発行制限期間は拒否される")
  void rejectsInvalidResendWindow(long seconds) {
    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            TTL, MAX_ATTEMPTS, SECRET, RESEND_COOLDOWN, Duration.ofSeconds(seconds), MAX_RESENDS);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("resendWindowValid");
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  @DisplayName("不正な最大再発行回数は拒否される")
  void rejectsInvalidMaxResends(int maxResends) {
    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            TTL, MAX_ATTEMPTS, SECRET, RESEND_COOLDOWN, RESEND_WINDOW, maxResends);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("maxResends");
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  @DisplayName("不正な最大認証失敗回数は拒否される")
  void rejectsInvalidMaxAttempts(int maxAttempts) {
    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            TTL, maxAttempts, SECRET, RESEND_COOLDOWN, RESEND_WINDOW, MAX_RESENDS);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("maxAttempts");
  }

  @Test
  @DisplayName("必須の期間設定が存在しない場合は拒否される")
  void rejectsNullDurations() {
    EmailVerificationProperties properties =
        new EmailVerificationProperties(null, MAX_ATTEMPTS, SECRET, null, null, MAX_RESENDS);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("ttl", "resendCooldown", "resendWindow");
  }

  @Test
  @DisplayName("1ミリ秒未満の期間設定は拒否される")
  void rejectsSubMillisecondDurations() {
    Duration invalidDuration = Duration.ofNanos(1);

    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            invalidDuration, MAX_ATTEMPTS, SECRET, invalidDuration, invalidDuration, MAX_RESENDS);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("ttlValid", "resendCooldownValid", "resendWindowValid");
  }

  @Test
  @DisplayName("HMAC秘密鍵は文字列表現に出力されない")
  void hidesHmacSecretInToString() {
    EmailVerificationProperties properties = createProperties();

    assertThat(properties.toString()).contains("hmacSecret=REDACTED").doesNotContain(SECRET);
  }

  private static EmailVerificationProperties createProperties() {
    return new EmailVerificationProperties(
        TTL, MAX_ATTEMPTS, SECRET, RESEND_COOLDOWN, RESEND_WINDOW, MAX_RESENDS);
  }
}
