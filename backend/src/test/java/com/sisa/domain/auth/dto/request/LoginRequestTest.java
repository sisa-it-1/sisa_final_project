package com.sisa.domain.auth.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("ログインリクエストのバリデーションテスト")
class LoginRequestTest {

  private static final String EMAIL = "user@example.com";

  private static final String PASSWORD = "TestPassword123!";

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
  @DisplayName("正常なログインリクエストを許可する")
  void acceptsValidRequest() {

    LoginRequest request = new LoginRequest(EMAIL, PASSWORD);

    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  @DisplayName("メールアドレスを正規化しパスワードは変更しない")
  void normalizesEmailWithoutChangingPassword() {

    String rawPassword = " TestPassword123! ";

    LoginRequest request = new LoginRequest("  USER@EXAMPLE.COM  ", rawPassword);

    assertThat(request.email()).isEqualTo(EMAIL);

    assertThat(request.password()).isEqualTo(rawPassword);

    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  @DisplayName("toStringにメールアドレスやパスワードを含めない")
  void doesNotExposeSensitiveInformation() {

    LoginRequest request = new LoginRequest(EMAIL, PASSWORD);

    assertThat(request.toString())
        .isEqualTo("LoginRequest[REDACTED]")
        .doesNotContain(EMAIL, PASSWORD);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("validPasswords")
  @DisplayName("許容範囲内のパスワードを受け付ける")
  void acceptsValidPasswords(String description, String password) {

    LoginRequest request = new LoginRequest(EMAIL, password);

    assertThat(validator.validate(request)).isEmpty();

    assertThat(request.password()).isEqualTo(password);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidRequests")
  @DisplayName("不正なログインリクエストを拒否する")
  void rejectsInvalidRequest(String description, LoginRequest request, String field) {

    assertThat(validator.validate(request))
        .anySatisfy(
            violation -> assertThat(violation.getPropertyPath().toString()).isEqualTo(field));
  }

  private static Stream<Arguments> validPasswords() {

    return Stream.of(
        Arguments.of("最小8文字のパスワード", "12345678"),
        Arguments.of("最大72バイトのASCIIパスワード", "a".repeat(72)),
        Arguments.of("最大72バイトの日本語パスワード", "あ".repeat(24)),
        Arguments.of("8コードポイントのUnicodeパスワード", "😀".repeat(8)));
  }

  private static Stream<Arguments> invalidRequests() {

    return Stream.of(
        Arguments.of("メールアドレスがnull", new LoginRequest(null, PASSWORD), "email"),
        Arguments.of("メールアドレスが空白", new LoginRequest("   ", PASSWORD), "email"),
        Arguments.of("メールアドレスの形式が不正", new LoginRequest("invalid-email", PASSWORD), "email"),
        Arguments.of(
            "メールアドレスに非ASCII文字を含む", new LoginRequest("ユーザー@example.com", PASSWORD), "email"),
        Arguments.of(
            "メールアドレスが254文字を超える",
            new LoginRequest("a".repeat(255) + "@example.com", PASSWORD),
            "email"),
        Arguments.of(
            "メールアドレスの内部に空白を含む", new LoginRequest("user name@example.com", PASSWORD), "email"),
        Arguments.of("パスワードがnull", new LoginRequest(EMAIL, null), "password"),
        Arguments.of("パスワードが空文字", new LoginRequest(EMAIL, ""), "password"),
        Arguments.of("パスワードが空白のみ", new LoginRequest(EMAIL, "        "), "password"),
        Arguments.of("パスワードが8文字未満", new LoginRequest(EMAIL, "1234567"), "password"),
        Arguments.of("ASCIIパスワードが72バイトを超える", new LoginRequest(EMAIL, "a".repeat(73)), "password"),
        Arguments.of("日本語パスワードが72バイトを超える", new LoginRequest(EMAIL, "あ".repeat(25)), "password"),
        Arguments.of("パスワードにNULL文字を含む", new LoginRequest(EMAIL, "Password123!\0"), "password"),
        Arguments.of(
            "パスワードに不正なUnicodeを含む", new LoginRequest(EMAIL, "Password123!\uD800"), "password"));
  }
}
