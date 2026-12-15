package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Refresh Token検証結果の単体テスト")
class VerifiedRefreshTokenTest {

  private static final long USER_ID = 1L;

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final Instant ISSUED_AT = Instant.parse("2026-12-13T07:00:00Z");

  private static final Instant EXPIRES_AT = ISSUED_AT.plusSeconds(604800);

  private final VerifiedRefreshToken verified =
      new VerifiedRefreshToken(USER_ID, FAMILY_ID, ISSUED_AT, EXPIRES_AT);

  @Test
  @DisplayName("検証済みTokenの各項目を取得する")
  void returnsVerifiedTokenInformation() {

    assertThat(verified.userId()).isEqualTo(USER_ID);

    assertThat(verified.familyId()).isEqualTo(FAMILY_ID);

    assertThat(verified.issuedAt()).isEqualTo(ISSUED_AT);

    assertThat(verified.expiresAt()).isEqualTo(EXPIRES_AT);
  }

  @Test
  @DisplayName("検証結果にToken原文やHashを保持しない")
  void doesNotContainTokenCredentials() {

    assertThat(VerifiedRefreshToken.class.getRecordComponents())
        .extracting(component -> component.getName())
        .containsExactly("userId", "familyId", "issuedAt", "expiresAt");
  }
}
