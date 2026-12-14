package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Refresh Token発行結果の単体テスト")
class IssuedRefreshTokenTest {

  private static final String TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final Instant ISSUED_AT = Instant.parse("2026-12-13T07:00:00Z");

  private static final Instant EXPIRES_AT = ISSUED_AT.plus(Duration.ofDays(7));

  private final IssuedRefreshToken issued =
      new IssuedRefreshToken(TOKEN_VALUE, FAMILY_ID, ISSUED_AT, EXPIRES_AT);

  @Test
  @DisplayName("発行結果の各項目を正常に取得する")
  void returnsIssuedTokenInformation() {

    assertThat(issued.tokenValue()).isEqualTo(TOKEN_VALUE);

    assertThat(issued.familyId()).isEqualTo(FAMILY_ID);

    assertThat(issued.issuedAt()).isEqualTo(ISSUED_AT);

    assertThat(issued.expiresAt()).isEqualTo(EXPIRES_AT);
  }

  @Test
  @DisplayName("有効期限を秒単位で取得する")
  void returnsExpiresInSeconds() {

    assertThat(issued.expiresInSeconds()).isEqualTo(604800L);
  }

  @Test
  @DisplayName("文字列表現にToken原文を含めない")
  void hidesTokenValueInToString() {

    assertThat(issued.toString())
        .contains("tokenValue=REDACTED")
        .contains(FAMILY_ID.toString())
        .contains(ISSUED_AT.toString())
        .contains(EXPIRES_AT.toString())
        .doesNotContain(TOKEN_VALUE);
  }
}
