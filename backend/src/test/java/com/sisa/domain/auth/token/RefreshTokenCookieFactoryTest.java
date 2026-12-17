package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.config.LoginCookieProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseCookie;

@DisplayName("Refresh Token Cookie生成テスト")
class RefreshTokenCookieFactoryTest {

  private static final String TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final Instant NOW = Instant.parse("2026-12-13T07:00:00Z");

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("設定に従ったCookieを生成する")
  void createsCookieWithExpectedAttributes(boolean secure) {

    RefreshTokenCookieFactory factory = createFactory(secure);

    IssuedRefreshToken issued = createIssuedToken(NOW, NOW.plus(Duration.ofDays(7)));

    ResponseCookie cookie = factory.create(issued);

    assertThat(cookie.getName()).isEqualTo("refresh_token");

    assertThat(cookie.getValue()).isEqualTo(TOKEN_VALUE);

    assertThat(cookie.isHttpOnly()).isTrue();

    assertThat(cookie.isSecure()).isEqualTo(secure);

    assertThat(cookie.getSameSite()).isEqualTo("Lax");

    assertThat(cookie.getPath()).isEqualTo("/api/auth");

    assertThat(cookie.getDomain()).isNullOrEmpty();

    assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofDays(7));

    assertThat(cookie.toString())
        .contains("HttpOnly", "SameSite=Lax", "Path=/api/auth", "Max-Age=604800");

    if (secure) {

      assertThat(cookie.toString()).contains("; Secure");

    } else {

      assertThat(cookie.toString()).doesNotContain("; Secure");
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("設定に従った削除用Cookieを生成する")
  void createsDeletionCookieWithExpectedAttributes(boolean secure) {

    RefreshTokenCookieFactory factory = createFactory(secure);

    ResponseCookie cookie = factory.createDeletionCookie();

    assertThat(cookie.getName()).isEqualTo("refresh_token");

    assertThat(cookie.getValue()).isEmpty();

    assertThat(cookie.isHttpOnly()).isTrue();

    assertThat(cookie.isSecure()).isEqualTo(secure);

    assertThat(cookie.getSameSite()).isEqualTo("Lax");

    assertThat(cookie.getPath()).isEqualTo("/api/auth");

    assertThat(cookie.getDomain()).isNullOrEmpty();

    assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);

    assertThat(cookie.toString())
        .startsWith("refresh_token=;")
        .contains("HttpOnly", "SameSite=Lax", "Path=/api/auth", "Max-Age=0")
        .doesNotContain("Domain=");

    if (secure) {

      assertThat(cookie.toString()).contains("; Secure");

    } else {

      assertThat(cookie.toString()).doesNotContain("; Secure");
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("発行用Cookieと削除用Cookieの共通属性が一致する")
  void usesConsistentAttributesForIssuedAndDeletionCookies(boolean secure) {

    RefreshTokenCookieFactory factory = createFactory(secure);

    IssuedRefreshToken issued = createIssuedToken(NOW, NOW.plus(Duration.ofDays(7)));

    ResponseCookie issuedCookie = factory.create(issued);

    ResponseCookie deletionCookie = factory.createDeletionCookie();

    assertThat(deletionCookie.getName()).isEqualTo(issuedCookie.getName());

    assertThat(deletionCookie.getPath()).isEqualTo(issuedCookie.getPath());

    assertThat(deletionCookie.getDomain()).isEqualTo(issuedCookie.getDomain());

    assertThat(deletionCookie.isHttpOnly()).isEqualTo(issuedCookie.isHttpOnly());

    assertThat(deletionCookie.isSecure()).isEqualTo(issuedCookie.isSecure());

    assertThat(deletionCookie.getSameSite()).isEqualTo(issuedCookie.getSameSite());

    assertThat(issuedCookie.getValue()).isEqualTo(TOKEN_VALUE);

    assertThat(issuedCookie.getMaxAge()).isEqualTo(Duration.ofDays(7));

    assertThat(deletionCookie.getValue()).isEmpty();

    assertThat(deletionCookie.getMaxAge()).isEqualTo(Duration.ZERO);
  }

  @Test
  @DisplayName("Tokenの残存有効期間をMax-Ageに設定する")
  void usesRemainingTokenLifetime() {

    IssuedRefreshToken issued = createIssuedToken(NOW.minusSeconds(120), NOW.plusSeconds(480));

    ResponseCookie cookie = createFactory(true).create(issued);

    assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofSeconds(480));
  }

  @Test
  @DisplayName("ミリ秒単位の残存期間を秒単位で切り捨てる")
  void roundsRemainingLifetimeDown() {

    IssuedRefreshToken issued = createIssuedToken(NOW.minusMillis(500), NOW.plusMillis(1500));

    ResponseCookie cookie = createFactory(true).create(issued);

    assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofSeconds(1));
  }

  @ParameterizedTest
  @ValueSource(longs = {-1000, 0, 1, 999})
  @DisplayName("残存有効期間が1秒未満の場合は拒否する")
  void rejectsInsufficientRemainingLifetime(long remainingMillis) {

    IssuedRefreshToken issued =
        createIssuedToken(NOW.minusSeconds(60), NOW.plusMillis(remainingMillis));

    assertThatThrownBy(() -> createFactory(true).create(issued))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Refresh token has insufficient remaining lifetime.");
  }

  @Test
  @DisplayName("未来の発行日時を持つTokenを拒否する")
  void rejectsFutureIssuedToken() {

    IssuedRefreshToken issued = createIssuedToken(NOW.plusMillis(1), NOW.plusSeconds(60));

    assertThatThrownBy(() -> createFactory(true).create(issued))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Refresh token issuance time is invalid.");
  }

  @ParameterizedTest
  @MethodSource("invalidTokens")
  @DisplayName("不正なTokenからCookieを生成しない")
  void rejectsInvalidTokenFormat(String tokenValue) {

    IssuedRefreshToken issued =
        new IssuedRefreshToken(tokenValue, FAMILY_ID, NOW, NOW.plusSeconds(60));

    assertThatThrownBy(() -> createFactory(true).create(issued))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid refresh token format.");
  }

  @Test
  @DisplayName("Tokenがnullの場合は拒否する")
  void rejectsNullIssuedToken() {

    assertThatThrownBy(() -> createFactory(true).create(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("Issued refresh token must not be null.");
  }

  @Test
  @DisplayName("Secure設定がnullの場合は拒否する")
  void rejectsMissingSecureConfiguration() {

    assertThatThrownBy(() -> new RefreshTokenCookieFactory(new LoginCookieProperties(null), CLOCK))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("Cookie Secure setting must not be null.");
  }

  private static RefreshTokenCookieFactory createFactory(boolean secure) {

    return new RefreshTokenCookieFactory(new LoginCookieProperties(secure), CLOCK);
  }

  private static IssuedRefreshToken createIssuedToken(Instant issuedAt, Instant expiresAt) {

    return new IssuedRefreshToken(TOKEN_VALUE, FAMILY_ID, issuedAt, expiresAt);
  }

  private static Stream<String> invalidTokens() {

    return Stream.of(
        null,
        "",
        " ",
        TOKEN_VALUE + "=",
        "A".repeat(42),
        "A".repeat(44),
        "+" + TOKEN_VALUE.substring(1),
        TOKEN_VALUE.substring(0, 42) + "9");
  }
}
