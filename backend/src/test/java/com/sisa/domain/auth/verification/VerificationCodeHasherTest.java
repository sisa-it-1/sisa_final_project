package com.sisa.domain.auth.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.config.EmailVerificationProperties;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("メール認証コードHMACテスト")
class VerificationCodeHasherTest {

  private static final long USER_ID = 42L;
  private static final String CODE = "012345";

  private static final String SECRET = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

  private final VerificationCodeHasher hasher = createHasher(SECRET);

  @Test
  @DisplayName("認証コードのHMACは64桁の16進数文字列で生成される")
  void generatesHexEncodedHmac() {
    String result = hasher.hash(USER_ID, CODE);

    assertThat(result).matches("[0-9a-f]{64}");
  }

  @Test
  @DisplayName("同じユーザーと認証コードから同じHMACが生成される")
  void generatesSameHmacForSameInput() {
    assertThat(hasher.hash(USER_ID, CODE)).isEqualTo(hasher.hash(USER_ID, CODE));
  }

  @Test
  @DisplayName("異なる認証コードから異なるHMACが生成される")
  void generatesDifferentHmacForDifferentCode() {
    assertThat(hasher.hash(USER_ID, CODE)).isNotEqualTo(hasher.hash(USER_ID, "654321"));
  }

  @Test
  @DisplayName("異なるユーザーから異なるHMACが生成される")
  void generatesDifferentHmacForDifferentUser() {
    assertThat(hasher.hash(USER_ID, CODE)).isNotEqualTo(hasher.hash(43L, CODE));
  }

  @Test
  @DisplayName("異なる秘密鍵から異なるHMACが生成される")
  void generatesDifferentHmacForDifferentSecret() {
    byte[] anotherKey = new byte[32];
    anotherKey[0] = 1;

    String anotherSecret = Base64.getEncoder().encodeToString(anotherKey);

    VerificationCodeHasher anotherHasher = createHasher(anotherSecret);

    assertThat(hasher.hash(USER_ID, CODE)).isNotEqualTo(anotherHasher.hash(USER_ID, CODE));
  }

  @Test
  @DisplayName("HMAC-SHA256の計算結果が期待値と一致する")
  void generatesExpectedHmac() {
    assertThat(hasher.hash(USER_ID, CODE))
        .isEqualTo("a884c045bd807171bb769e6c18c9f8aefe7ac85941e863eb4d1cd67abb71d99f");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"12345", "1234567", "abcdef", "12345a", "123 45"})
  @DisplayName("不正な形式の認証コードは拒否される")
  void rejectsInvalidCode(String code) {
    assertThatThrownBy(() -> hasher.hash(USER_ID, code))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("不正なユーザーIDは拒否される")
  void rejectsInvalidUserId(long userId) {
    assertThatThrownBy(() -> hasher.hash(userId, CODE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Base64形式ではない秘密鍵は拒否される")
  void rejectsInvalidBase64Secret() {
    assertThatThrownBy(() -> createHasher("invalid-secret!"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Base64");
  }

  @Test
  @DisplayName("32バイト未満の秘密鍵は拒否される")
  void rejectsShortSecret() {
    String shortSecret = Base64.getEncoder().encodeToString(new byte[16]);

    assertThatThrownBy(() -> createHasher(shortSecret))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("32 bytes");
  }

  private static VerificationCodeHasher createHasher(String secret) {
    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            Duration.ofMinutes(5), 5, secret, Duration.ofSeconds(60), Duration.ofHours(1), 3);

    return new VerificationCodeHasher(properties);
  }
}
