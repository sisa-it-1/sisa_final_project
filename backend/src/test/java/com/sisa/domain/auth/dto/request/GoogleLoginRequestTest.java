package com.sisa.domain.auth.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Googleログインリクエスト検証テスト")
class GoogleLoginRequestTest {

  private static final String CREDENTIAL = "mock.google.id-token";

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
  @DisplayName("正常なCredentialを受け付ける")
  void acceptsValidCredential() {

    GoogleLoginRequest request = new GoogleLoginRequest(CREDENTIAL);

    assertThat(validator.validate(request)).isEmpty();

    assertThat(request.credential()).isEqualTo(CREDENTIAL);
  }

  @Test
  @DisplayName("最大8192文字のCredentialを受け付ける")
  void acceptsMaximumLength() {

    GoogleLoginRequest request = new GoogleLoginRequest("a".repeat(8192));

    assertThat(validator.validate(request)).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "\t"})
  @DisplayName("欠落または空白のCredentialを拒否する")
  void rejectsMissingCredential(String credential) {

    GoogleLoginRequest request = new GoogleLoginRequest(credential);

    assertThat(validator.validate(request))
        .anySatisfy(
            violation ->
                assertThat(violation.getPropertyPath().toString()).isEqualTo("credential"));
  }

  @Test
  @DisplayName("8192文字を超えるCredentialを拒否する")
  void rejectsOversizedCredential() {

    GoogleLoginRequest request = new GoogleLoginRequest("a".repeat(8193));

    assertThat(validator.validate(request))
        .anySatisfy(
            violation ->
                assertThat(violation.getPropertyPath().toString()).isEqualTo("credential"));
  }

  @Test
  @DisplayName("toStringにCredentialを含めない")
  void doesNotExposeCredential() {

    GoogleLoginRequest request = new GoogleLoginRequest(CREDENTIAL);

    assertThat(request.toString())
        .isEqualTo("GoogleLoginRequest[REDACTED]")
        .doesNotContain(CREDENTIAL);
  }
}
