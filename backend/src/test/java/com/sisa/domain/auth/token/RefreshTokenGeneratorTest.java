package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("Refresh Token生成および形式検証テスト")
class RefreshTokenGeneratorTest {

  private static final String VALID_TOKEN = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  @Test
  @DisplayName("32バイトの乱数をBase64 URL-safe形式に変換する")
  void generatesTokenFromRandomBytes() {

    SecureRandom secureRandom = mock(SecureRandom.class);

    doAnswer(
            invocation -> {
              byte[] bytes = invocation.getArgument(0);

              assertThat(bytes).hasSize(32);

              for (int index = 0; index < bytes.length; index++) {

                bytes[index] = (byte) index;
              }

              return null;
            })
        .when(secureRandom)
        .nextBytes(any(byte[].class));

    RefreshTokenGenerator generator = new RefreshTokenGenerator(secureRandom);

    String token = generator.generate();

    assertThat(token).isEqualTo(VALID_TOKEN);

    verify(secureRandom).nextBytes(any(byte[].class));
  }

  @Test
  @DisplayName("43文字のURL-safe Tokenを生成する")
  void generatesValidToken() {

    RefreshTokenGenerator generator = new RefreshTokenGenerator(new SecureRandom());

    String token = generator.generate();

    assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]{43}").doesNotContain("=");

    assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);

    assertThat(RefreshTokenGenerator.isValidToken(token)).isTrue();
  }

  @Test
  @DisplayName("連続して生成したTokenが重複しない")
  void generatesDistinctTokens() {

    RefreshTokenGenerator generator = new RefreshTokenGenerator(new SecureRandom());

    Set<String> tokens = new HashSet<>();

    for (int index = 0; index < 1000; index++) {

      String token = generator.generate();

      assertThat(RefreshTokenGenerator.isValidToken(token)).isTrue();

      tokens.add(token);
    }

    assertThat(tokens).hasSize(1000);
  }

  @ParameterizedTest
  @MethodSource("validTokens")
  @DisplayName("正規のBase64 URL-safe形式を許可する")
  void acceptsValidToken(String token) {

    assertThat(RefreshTokenGenerator.isValidToken(token)).isTrue();
  }

  @ParameterizedTest
  @MethodSource("invalidTokens")
  @DisplayName("不正なToken形式を拒否する")
  void rejectsInvalidToken(String token) {

    assertThat(RefreshTokenGenerator.isValidToken(token)).isFalse();
  }

  @Test
  @DisplayName("非正規のBase64エンコードを拒否する")
  void rejectsNonCanonicalEncoding() {

    String nonCanonicalToken = VALID_TOKEN.substring(0, 42) + "9";

    assertThat(nonCanonicalToken).hasSize(43).matches("[A-Za-z0-9_-]{43}");

    assertThat(Base64.getUrlDecoder().decode(nonCanonicalToken))
        .isEqualTo(Base64.getUrlDecoder().decode(VALID_TOKEN));

    assertThat(RefreshTokenGenerator.isValidToken(nonCanonicalToken)).isFalse();
  }

  private static Stream<String> validTokens() {

    return Stream.of(VALID_TOKEN, "A".repeat(43), "_".repeat(42) + "8", "-".repeat(42) + "A");
  }

  private static Stream<String> invalidTokens() {

    return Stream.of(
        null,
        "",
        " ",
        "A".repeat(42),
        "A".repeat(44),
        VALID_TOKEN + "=",
        "+" + VALID_TOKEN.substring(1),
        "/" + VALID_TOKEN.substring(1),
        " " + VALID_TOKEN.substring(1),
        "\t" + VALID_TOKEN.substring(1),
        "\n" + VALID_TOKEN.substring(1),
        "あ" + VALID_TOKEN.substring(1),
        "A".repeat(42) + "B");
  }
}
