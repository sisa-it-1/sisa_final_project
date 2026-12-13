package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("ログインCookie設定のバリデーションテスト")
class LoginCookiePropertiesTest {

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

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("明示的なSecure設定を許可する")
  void acceptsExplicitSecureSetting(boolean secure) {

    LoginCookieProperties properties = new LoginCookieProperties(secure);

    assertThat(validator.validate(properties)).isEmpty();

    assertThat(properties.secure()).isEqualTo(secure);
  }

  @Test
  @DisplayName("Secure設定が未指定の場合は拒否する")
  void rejectsMissingSecureSetting() {

    LoginCookieProperties properties = new LoginCookieProperties(null);

    assertThat(validator.validate(properties))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("secure");
  }
}
