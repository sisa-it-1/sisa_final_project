package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("Refresh Tokenハッシュ化テスト")
class RefreshTokenHasherTest {

  private static final String VALID_TOKEN = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String EXPECTED_HASH =
      "ea866a757e4c38babfa8127cbe9a409d3e1f93a00ff1488ff735fcf917afffd0";

  private final RefreshTokenHasher hasher = new RefreshTokenHasher();

  @Test
  @DisplayName("SHA-256による正しいハッシュ値を生成する")
  void generatesExpectedHash() {

    String hash = hasher.hash(VALID_TOKEN);

    assertThat(hash).isEqualTo(EXPECTED_HASH);
  }

  @Test
  @DisplayName("64文字の小文字16進数ハッシュを生成する")
  void generatesLowercaseHexHash() {

    String hash = hasher.hash(VALID_TOKEN);

    assertThat(hash).hasSize(64).matches("[0-9a-f]{64}");
  }

  @Test
  @DisplayName("同一Tokenから同一ハッシュ値を生成する")
  void generatesSameHashForSameToken() {

    String firstHash = hasher.hash(VALID_TOKEN);

    String secondHash = hasher.hash(VALID_TOKEN);

    assertThat(firstHash).isEqualTo(secondHash);
  }

  @Test
  @DisplayName("異なるTokenから異なるハッシュ値を生成する")
  void generatesDifferentHashes() {

    String anotherToken = "A".repeat(43);

    assertThat(hasher.hash(VALID_TOKEN)).isNotEqualTo(hasher.hash(anotherToken));
  }

  @Test
  @DisplayName("ハッシュ値にToken原文を含めない")
  void doesNotIncludeRawToken() {

    assertThat(hasher.hash(VALID_TOKEN)).doesNotContain(VALID_TOKEN);
  }

  @ParameterizedTest
  @MethodSource("invalidTokens")
  @DisplayName("不正なTokenのハッシュ化を拒否する")
  void rejectsInvalidToken(String token) {

    assertThatIllegalArgumentException()
        .isThrownBy(() -> hasher.hash(token))
        .withMessage("Invalid refresh token format.")
        .withNoCause();
  }

  private static Stream<String> invalidTokens() {

    return Stream.of(
        null,
        "",
        " ",
        "invalid-refresh-token",
        "A".repeat(42),
        "A".repeat(44),
        VALID_TOKEN + "=",
        "+" + VALID_TOKEN.substring(1),
        VALID_TOKEN.substring(0, 42) + "9");
  }
}
