package com.sisa.domain.organization.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class TenantRequestTest {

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
  void acceptsValidTenantName() {
    assertValidName("株式会社つなぐ");
  }

  @Test
  void normalizesTenantName() {
    String name = "  株式会社つなぐ  ";

    TenantCreateRequest createRequest = new TenantCreateRequest(name);
    TenantUpdateRequest updateRequest = new TenantUpdateRequest(name);

    assertThat(createRequest.name()).isEqualTo("株式会社つなぐ");
    assertThat(updateRequest.name()).isEqualTo("株式会社つなぐ");

    assertThat(validator.validate(createRequest)).isEmpty();
    assertThat(validator.validate(updateRequest)).isEmpty();
  }

  @Test
  void normalizesFullWidthWhitespace() {
    String name = "\u3000株式会社つなぐ\u3000";

    TenantCreateRequest createRequest = new TenantCreateRequest(name);
    TenantUpdateRequest updateRequest = new TenantUpdateRequest(name);

    assertThat(createRequest.name()).isEqualTo("株式会社つなぐ");
    assertThat(updateRequest.name()).isEqualTo("株式会社つなぐ");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   ", "\t\n", "\u3000"})
  void rejectsNullOrBlankTenantName(String name) {
    assertInvalidName(name);
  }

  @Test
  void acceptsTenantNameWithOneCharacter() {
    assertValidName("A");
  }

  @Test
  void acceptsTenantNameWith100Characters() {
    assertValidName("あ".repeat(100));
  }

  @Test
  void rejectsTenantNameLongerThan100Characters() {
    assertInvalidName("あ".repeat(101));
  }

  @Test
  void validatesNameLengthAfterNormalization() {
    String name = "あ".repeat(100);
    String input = "  " + name + "  ";

    TenantCreateRequest createRequest = new TenantCreateRequest(input);
    TenantUpdateRequest updateRequest = new TenantUpdateRequest(input);

    assertThat(createRequest.name()).isEqualTo(name);
    assertThat(updateRequest.name()).isEqualTo(name);

    assertThat(validator.validate(createRequest)).isEmpty();
    assertThat(validator.validate(updateRequest)).isEmpty();
  }

  @Test
  void accepts100UnicodeCodePoints() {
    assertValidName("😀".repeat(100));
  }

  @Test
  void rejectsMoreThan100UnicodeCodePoints() {
    assertInvalidName("😀".repeat(101));
  }

  private void assertValidName(String name) {
    assertThat(validator.validate(new TenantCreateRequest(name))).isEmpty();
    assertThat(validator.validate(new TenantUpdateRequest(name))).isEmpty();
  }

  private void assertInvalidName(String name) {
    assertThat(validator.validate(new TenantCreateRequest(name)))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("name");

    assertThat(validator.validate(new TenantUpdateRequest(name)))
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("name");
  }
}
