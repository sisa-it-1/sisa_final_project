package com.sisa.domain.auth.google;

import com.sisa.domain.auth.config.GoogleChallengeProperties;
import com.sisa.domain.auth.config.LoginCookieProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class GoogleChallengeCookie {

  static final String NAME = "google_auth_challenge";

  private final LoginCookieProperties cookieProperties;

  private final GoogleChallengeProperties properties;

  public ResponseCookie create(String challengeId) {

    if (!GoogleChallengeSecrets.isValid(challengeId)) {

      throw invalid();
    }

    return builder(challengeId).maxAge(properties.ttl()).build();
  }

  public ResponseCookie createDeletionCookie() {

    return builder("").maxAge(Duration.ZERO).build();
  }

  public String resolve(HttpServletRequest request) {

    Cookie[] cookies = request.getCookies();

    String value = null;

    boolean found = false;

    if (cookies != null) {

      for (Cookie cookie : cookies) {

        if (!NAME.equals(cookie.getName())) {

          continue;
        }

        if (found) {

          throw invalid();
        }

        found = true;

        value = cookie.getValue();
      }
    }

    if (!GoogleChallengeSecrets.isValid(value)) {

      throw invalid();
    }

    return value;
  }

  private ResponseCookie.ResponseCookieBuilder builder(String value) {

    return ResponseCookie.from(NAME, value)
        .httpOnly(true)
        .secure(Objects.requireNonNull(cookieProperties.secure()))
        .sameSite("Lax")
        .path("/api/auth/google");
  }

  private static BusinessException invalid() {

    return new BusinessException(AuthErrorCode.GOOGLE_CHALLENGE_INVALID);
  }
}
