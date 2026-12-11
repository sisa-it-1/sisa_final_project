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

@DisplayName("メール認証コード再発行リクエストのバリデーションテスト")
class ResendVerificationRequestTest {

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
  @DisplayName("正常な再発行リクエストを許可する")
  void acceptsValidRequest() {

    ResendVerificationRequest request = new ResendVerificationRequest(EMAIL, PASSWORD);

    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  @DisplayName("メールアドレスを正規化しパスワードは変更しない")
  void normalizesEmailWithoutChangingPassword() {

    ResendVerificationRequest request =
        new ResendVerificationRequest("  USER@EXAMPLE.COM  ", " TestPassword123! ");

    assertThat(request.email()).isEqualTo(EMAIL);

    assertThat(request.password()).isEqualTo(" TestPassword123! ");

    assertThat(validator.validate(request)).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidRequests")
  @DisplayName("不正な再発行リクエストを拒否する")
  void rejectsInvalidRequest(String description, ResendVerificationRequest request, String field) {

    assertThat(validator.validate(request))
        .anySatisfy(
            violation -> assertThat(violation.getPropertyPath().toString()).isEqualTo(field));
  }

  @Test
  @DisplayName("toStringにメールアドレスとパスワードを含めない")
  void doesNotExposeSensitiveInformation() {

    ResendVerificationRequest request = new ResendVerificationRequest(EMAIL, PASSWORD);

    assertThat(request.toString())
        .isEqualTo("ResendVerificationRequest[REDACTED]")
        .doesNotContain(EMAIL, PASSWORD);
  }

  private static Stream<Arguments> invalidRequests() {

    return Stream.of(
        Arguments.of("メールアドレスがnull", new ResendVerificationRequest(null, PASSWORD), "email"),
        Arguments.of("メールアドレスが空白", new ResendVerificationRequest("   ", PASSWORD), "email"),
        Arguments.of(
            "メールアドレスの形式が不正", new ResendVerificationRequest("invalid-email", PASSWORD), "email"),
        Arguments.of(
            "メールアドレスに非ASCII文字を含む",
            new ResendVerificationRequest("ユーザー@example.com", PASSWORD),
            "email"),
        Arguments.of(
            "メールアドレスが254文字を超える",
            new ResendVerificationRequest("a".repeat(255) + "@example.com", PASSWORD),
            "email"),
        Arguments.of("パスワードがnull", new ResendVerificationRequest(EMAIL, null), "password"),
        Arguments.of("パスワードが空白", new ResendVerificationRequest(EMAIL, "        "), "password"),
        Arguments.of("パスワードが8文字未満", new ResendVerificationRequest(EMAIL, "1234567"), "password"),
        Arguments.of(
            "パスワードが72バイトを超える", new ResendVerificationRequest(EMAIL, "あ".repeat(25)), "password"));
  }
}
