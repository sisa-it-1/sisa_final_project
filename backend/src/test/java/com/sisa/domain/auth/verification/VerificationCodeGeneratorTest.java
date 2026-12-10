package com.sisa.domain.auth.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.security.SecureRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("メール認証コード生成テスト")
class VerificationCodeGeneratorTest {

  @Test
  @DisplayName("認証コードは数字6桁で生成される")
  void generatesSixDigitCode() {
    VerificationCodeGenerator generator = new VerificationCodeGenerator();

    assertThat(generator.generate()).matches("[0-9]{6}");
  }

  @Test
  @DisplayName("認証コードを繰り返し生成しても数字6桁の形式が維持される")
  void maintainsCodeFormatAcrossMultipleGenerations() {
    VerificationCodeGenerator generator = new VerificationCodeGenerator();

    for (int i = 0; i < 1000; i++) {
      assertThat(generator.generate()).matches("[0-9]{6}");
    }
  }

  @ParameterizedTest
  @CsvSource({
    "0, 000000",
    "1, 000001",
    "1234, 001234",
    "12345, 012345",
    "123456, 123456",
    "999999, 999999"
  })
  @DisplayName("認証コードの先頭に必要なゼロが補完される")
  void padsCodeWithLeadingZeros(int randomValue, String expectedCode) {
    SecureRandom secureRandom = mock(SecureRandom.class);

    when(secureRandom.nextInt(1_000_000)).thenReturn(randomValue);

    VerificationCodeGenerator generator = new VerificationCodeGenerator(secureRandom);

    assertThat(generator.generate()).isEqualTo(expectedCode);
  }
}
