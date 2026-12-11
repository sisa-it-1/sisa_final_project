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

@DisplayName("メールアドレス認証リクエストのバリデーションテスト")
class VerifyEmailRequestTest {

  private static final String EMAIL = "user@example.com";
  private static final String PASSWORD = "TestPassword123!";
  private static final String CODE = "012345";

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
  @DisplayName("正常なメール認証リクエストを許可する")
  void acceptsValidRequest() {

    VerifyEmailRequest request = new VerifyEmailRequest(EMAIL, PASSWORD, CODE);

    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  @DisplayName("メールアドレスを正規化しパスワードと認証コードは変更しない")
  void normalizesEmailWithoutChangingCredentials() {

    VerifyEmailRequest request =
        new VerifyEmailRequest("  USER@EXAMPLE.COM  ", " TestPassword123! ", CODE);

    assertThat(request.email()).isEqualTo(EMAIL);
    assertThat(request.password()).isEqualTo(" TestPassword123! ");
    assertThat(request.code()).isEqualTo(CODE);

    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  @DisplayName("認証コードの先頭の0を許可する")
  void acceptsCodeWithLeadingZero() {

    VerifyEmailRequest request = new VerifyEmailRequest(EMAIL, PASSWORD, "000000");

    assertThat(validator.validate(request)).isEmpty();
    assertThat(request.code()).isEqualTo("000000");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidRequests")
  @DisplayName("不正な入力値を拒否する")
  void rejectsInvalidRequest(String description, VerifyEmailRequest request, String field) {

    assertThat(validator.validate(request))
        .anySatisfy(
            violation -> assertThat(violation.getPropertyPath().toString()).isEqualTo(field));
  }

  @Test
  @DisplayName("toStringにメールアドレスや機密情報を含めない")
  void doesNotExposeSensitiveInformation() {

    VerifyEmailRequest request = new VerifyEmailRequest(EMAIL, PASSWORD, CODE);

    assertThat(request.toString())
        .isEqualTo("VerifyEmailRequest[REDACTED]")
        .doesNotContain(EMAIL, PASSWORD, CODE);
  }

  private static Stream<Arguments> invalidRequests() {

    return Stream.of(
        Arguments.of("メールアドレスがnull", new VerifyEmailRequest(null, PASSWORD, CODE), "email"),
        Arguments.of("メールアドレスが空白", new VerifyEmailRequest("   ", PASSWORD, CODE), "email"),
        Arguments.of(
            "メールアドレスの形式が不正", new VerifyEmailRequest("invalid-email", PASSWORD, CODE), "email"),
        Arguments.of(
            "メールアドレスに非ASCII文字を含む",
            new VerifyEmailRequest("ユーザー@example.com", PASSWORD, CODE),
            "email"),
        Arguments.of(
            "メールアドレスが254文字を超える",
            new VerifyEmailRequest("a".repeat(255) + "@example.com", PASSWORD, CODE),
            "email"),
        Arguments.of("パスワードがnull", new VerifyEmailRequest(EMAIL, null, CODE), "password"),
        Arguments.of("パスワードが空白", new VerifyEmailRequest(EMAIL, "        ", CODE), "password"),
        Arguments.of("パスワードが8文字未満", new VerifyEmailRequest(EMAIL, "1234567", CODE), "password"),
        Arguments.of(
            "パスワードが72バイトを超える", new VerifyEmailRequest(EMAIL, "あ".repeat(25), CODE), "password"),
        Arguments.of("認証コードがnull", new VerifyEmailRequest(EMAIL, PASSWORD, null), "code"),
        Arguments.of("認証コードが空文字", new VerifyEmailRequest(EMAIL, PASSWORD, ""), "code"),
        Arguments.of("認証コードが5桁", new VerifyEmailRequest(EMAIL, PASSWORD, "12345"), "code"),
        Arguments.of("認証コードが7桁", new VerifyEmailRequest(EMAIL, PASSWORD, "1234567"), "code"),
        Arguments.of("認証コードに英字を含む", new VerifyEmailRequest(EMAIL, PASSWORD, "12ab56"), "code"),
        Arguments.of("認証コードに全角数字を含む", new VerifyEmailRequest(EMAIL, PASSWORD, "１２３４５６"), "code"),
        Arguments.of("認証コードに空白を含む", new VerifyEmailRequest(EMAIL, PASSWORD, " 123456 "), "code"));
  }
}
