package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Refresh Token Rotation結果モデルの単体テスト")
class RotatedRefreshTokenTest {

  private static final String TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final Instant ISSUED_AT = Instant.parse("2026-12-14T03:00:00Z");

  private static final Instant EXPIRES_AT = ISSUED_AT.plusSeconds(3600);

  private final IssuedRefreshToken issued =
      new IssuedRefreshToken(TOKEN_VALUE, FAMILY_ID, ISSUED_AT, EXPIRES_AT);

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("有効な会員IDと新しいRefresh Tokenを保持する")
  void retainsRotationInformation(long userId) {

    RotatedRefreshToken rotated = new RotatedRefreshToken(userId, issued, TenantContext.account());

    assertThat(rotated.userId()).isEqualTo(userId);

    assertThat(rotated.refreshToken()).isSameAs(issued);

    assertThat(rotated.tenantContext()).isEqualTo(TenantContext.account());

    assertThat(rotated.refreshToken().tokenValue()).isEqualTo(TOKEN_VALUE);

    assertThat(rotated.refreshToken().familyId()).isEqualTo(FAMILY_ID);

    assertThat(rotated.refreshToken().issuedAt()).isEqualTo(ISSUED_AT);

    assertThat(rotated.refreshToken().expiresAt()).isEqualTo(EXPIRES_AT);

    assertThat(rotated.refreshToken().expiresInSeconds()).isEqualTo(3600L);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("正の整数ではない会員IDを拒否する")
  void rejectsInvalidUserId(long userId) {

    assertThatThrownBy(() -> new RotatedRefreshToken(userId, issued, TenantContext.account()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("User ID must be a positive integer.");
  }

  @Test
  @DisplayName("nullのRefresh Token情報を拒否する")
  void rejectsNullRefreshToken() {

    assertThatThrownBy(() -> new RotatedRefreshToken(1L, null, TenantContext.account()))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("Refresh token must not be null.");
  }

  @Test
  @DisplayName("toStringにToken原文や会員情報を含めない")
  void doesNotExposeSensitiveInformation() {

    long userId = 123456789L;

    RotatedRefreshToken rotated = new RotatedRefreshToken(userId, issued, TenantContext.account());

    assertThat(rotated.toString())
        .isEqualTo("RotatedRefreshToken[REDACTED]")
        .doesNotContain(
            TOKEN_VALUE,
            Long.toString(userId),
            FAMILY_ID.toString(),
            ISSUED_AT.toString(),
            EXPIRES_AT.toString());
  }

  @Test
  @DisplayName("認証コンテキストがnullの場合は拒否する")
  void rejectsNullTenantContext() {

    assertThatThrownBy(() -> new RotatedRefreshToken(1L, issued, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("Tenant context must not be null.");
  }
}
