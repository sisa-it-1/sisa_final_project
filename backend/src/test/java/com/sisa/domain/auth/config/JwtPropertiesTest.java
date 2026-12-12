package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Duration;
import java.util.Base64;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("JWT設定のバリデーションテスト")
class JwtPropertiesTest {

  private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  private static final String ISSUER = "tsunagu-work";

  private static final String AUDIENCE = "tsunagu-work-api";

  private static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(15);

  private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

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
  @DisplayName("正常なJWT設定は許可される")
  void acceptsValidProperties() {

    JwtProperties properties = createProperties();

    assertThat(validator.validate(properties)).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "invalid-secret!", "YWJj"})
  @DisplayName("不正なJWT秘密鍵を拒否する")
  void rejectsInvalidSecret(String secret) {

    JwtProperties properties =
        new JwtProperties(secret, ISSUER, AUDIENCE, ACCESS_TOKEN_TTL, CLOCK_SKEW);

    assertViolation(properties, "secretValid");
  }

  @Test
  @DisplayName("31バイトのJWT秘密鍵を拒否する")
  void rejectsSecretBelowMinimumLength() {

    String secret = Base64.getEncoder().encodeToString(new byte[31]);

    JwtProperties properties =
        new JwtProperties(secret, ISSUER, AUDIENCE, ACCESS_TOKEN_TTL, CLOCK_SKEW);

    assertViolation(properties, "secretValid");
  }

  @ParameterizedTest
  @ValueSource(ints = {32, 33, 64})
  @DisplayName("32バイト以上のJWT秘密鍵は許可される")
  void acceptsValidSecretLength(int length) {

    String secret = Base64.getEncoder().encodeToString(new byte[length]);

    JwtProperties properties =
        new JwtProperties(secret, ISSUER, AUDIENCE, ACCESS_TOKEN_TTL, CLOCK_SKEW);

    assertThat(validator.validate(properties)).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", " tsunagu-work", "tsunagu-work ", "tsunagu work"})
  @DisplayName("不正なIssuerを拒否する")
  void rejectsInvalidIssuer(String issuer) {

    JwtProperties properties =
        new JwtProperties(SECRET, issuer, AUDIENCE, ACCESS_TOKEN_TTL, CLOCK_SKEW);

    assertViolation(properties, "issuer");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", " tsunagu-work-api", "tsunagu-work-api ", "tsunagu work api"})
  @DisplayName("不正なAudienceを拒否する")
  void rejectsInvalidAudience(String audience) {

    JwtProperties properties =
        new JwtProperties(SECRET, ISSUER, audience, ACCESS_TOKEN_TTL, CLOCK_SKEW);

    assertViolation(properties, "audience");
  }

  @ParameterizedTest
  @MethodSource("invalidAccessTokenTtls")
  @DisplayName("不正なAccess Token有効期限を拒否する")
  void rejectsInvalidAccessTokenTtl(Duration ttl) {

    JwtProperties properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, ttl, Duration.ZERO);

    assertViolation(properties, "accessTokenTtlValid");
  }

  @Test
  @DisplayName("Access Token有効期限が未設定の場合は拒否する")
  void rejectsMissingAccessTokenTtl() {

    JwtProperties properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, null, CLOCK_SKEW);

    assertViolation(properties, "accessTokenTtl");
  }

  @ParameterizedTest
  @MethodSource("validAccessTokenTtls")
  @DisplayName("許容範囲内のAccess Token有効期限は許可される")
  void acceptsValidAccessTokenTtl(Duration ttl) {

    JwtProperties properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, ttl, Duration.ZERO);

    assertThat(validator.validate(properties)).isEmpty();
  }

  @ParameterizedTest
  @MethodSource("invalidClockSkews")
  @DisplayName("不正なClock Skewを拒否する")
  void rejectsInvalidClockSkew(Duration clockSkew) {

    JwtProperties properties =
        new JwtProperties(SECRET, ISSUER, AUDIENCE, ACCESS_TOKEN_TTL, clockSkew);

    assertViolation(properties, "clockSkewValid");
  }

  @Test
  @DisplayName("Clock Skewが未設定の場合は拒否する")
  void rejectsMissingClockSkew() {

    JwtProperties properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, ACCESS_TOKEN_TTL, null);

    assertViolation(properties, "clockSkew");
  }

  @ParameterizedTest
  @MethodSource("validClockSkews")
  @DisplayName("許容範囲内のClock Skewは許可される")
  void acceptsValidClockSkew(Duration clockSkew) {

    JwtProperties properties =
        new JwtProperties(SECRET, ISSUER, AUDIENCE, ACCESS_TOKEN_TTL, clockSkew);

    assertThat(validator.validate(properties)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(longs = {10, 11})
  @DisplayName("Access Token有効期限以上のClock Skewを拒否する")
  void rejectsClockSkewGreaterThanOrEqualToTtl(long skewSeconds) {

    JwtProperties properties =
        new JwtProperties(
            SECRET, ISSUER, AUDIENCE, Duration.ofSeconds(10), Duration.ofSeconds(skewSeconds));

    assertViolation(properties, "clockSkewShorterThanTtl");
  }

  @Test
  @DisplayName("Access Token有効期限より短いClock Skewは許可される")
  void acceptsClockSkewShorterThanTtl() {

    JwtProperties properties =
        new JwtProperties(SECRET, ISSUER, AUDIENCE, Duration.ofSeconds(10), Duration.ofSeconds(9));

    assertThat(validator.validate(properties)).isEmpty();
  }

  @Test
  @DisplayName("JWT秘密鍵を文字列表現に出力しない")
  void hidesSecretInToString() {

    JwtProperties properties = createProperties();

    assertThat(properties.toString())
        .contains("secret=REDACTED")
        .contains(ISSUER)
        .contains(AUDIENCE)
        .doesNotContain(SECRET);
  }

  private static JwtProperties createProperties() {

    return new JwtProperties(SECRET, ISSUER, AUDIENCE, ACCESS_TOKEN_TTL, CLOCK_SKEW);
  }

  private static void assertViolation(JwtProperties properties, String propertyPath) {

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains(propertyPath);
  }

  private static Stream<Duration> invalidAccessTokenTtls() {

    return Stream.of(
        Duration.ZERO,
        Duration.ofSeconds(-1),
        Duration.ofMillis(999),
        Duration.ofMillis(1500),
        Duration.ofHours(1).plusSeconds(1));
  }

  private static Stream<Duration> validAccessTokenTtls() {

    return Stream.of(Duration.ofSeconds(1), Duration.ofMinutes(15), Duration.ofHours(1));
  }

  private static Stream<Duration> invalidClockSkews() {

    return Stream.of(Duration.ofSeconds(-1), Duration.ofMillis(500), Duration.ofSeconds(61));
  }

  private static Stream<Duration> validClockSkews() {

    return Stream.of(Duration.ZERO, Duration.ofSeconds(30), Duration.ofSeconds(60));
  }
}
