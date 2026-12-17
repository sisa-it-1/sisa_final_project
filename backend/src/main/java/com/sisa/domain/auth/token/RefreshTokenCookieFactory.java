package com.sisa.domain.auth.token;

import com.sisa.domain.auth.config.LoginCookieProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
public class RefreshTokenCookieFactory {

  static final String COOKIE_NAME = "refresh_token";

  private static final String COOKIE_PATH = "/api/auth";

  private static final String SAME_SITE = "Lax";

  private final LoginCookieProperties properties;

  private final Clock clock;

  public RefreshTokenCookieFactory(
      LoginCookieProperties properties, @Qualifier("jwtClock") Clock clock) {

    this.properties = properties;
    this.clock = clock;

    Objects.requireNonNull(properties.secure(), "Cookie Secure setting must not be null.");
  }

  public ResponseCookie create(IssuedRefreshToken issuedToken) {

    Objects.requireNonNull(issuedToken, "Issued refresh token must not be null.");

    if (!RefreshTokenGenerator.isValidToken(issuedToken.tokenValue())) {

      throw new IllegalArgumentException("Invalid refresh token format.");
    }

    Instant now = clock.instant();

    if (issuedToken.issuedAt().isAfter(now)) {

      throw new IllegalStateException("Refresh token issuance time is invalid.");
    }

    long remainingSeconds = Duration.between(now, issuedToken.expiresAt()).toSeconds();

    if (remainingSeconds <= 0) {

      throw new IllegalStateException("Refresh token has insufficient remaining lifetime.");
    }

    return createCookieBuilder(issuedToken.tokenValue())
        .maxAge(Duration.ofSeconds(remainingSeconds))
        .build();
  }

  public ResponseCookie createDeletionCookie() {

    return createCookieBuilder("").maxAge(Duration.ZERO).build();
  }

  private ResponseCookie.ResponseCookieBuilder createCookieBuilder(String value) {

    return ResponseCookie.from(COOKIE_NAME, value)
        .httpOnly(true)
        .secure(properties.secure())
        .sameSite(SAME_SITE)
        .path(COOKIE_PATH);
  }
}
