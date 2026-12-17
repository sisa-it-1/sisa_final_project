package com.sisa.domain.auth.token;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
public class RefreshTokenCookieResolver {

  public String resolve(HttpServletRequest request) {

    Cookie[] cookies = request.getCookies();

    if (cookies == null || cookies.length == 0) {

      throw invalidToken();
    }

    Cookie refreshTokenCookie = null;

    for (Cookie cookie : cookies) {

      if (!RefreshTokenCookieFactory.COOKIE_NAME.equals(cookie.getName())) {

        continue;
      }

      if (refreshTokenCookie != null) {

        throw invalidToken();
      }

      refreshTokenCookie = cookie;
    }

    if (refreshTokenCookie == null) {

      throw invalidToken();
    }

    String tokenValue = refreshTokenCookie.getValue();

    if (!RefreshTokenGenerator.isValidToken(tokenValue)) {

      throw invalidToken();
    }

    return tokenValue;
  }

  private static BusinessException invalidToken() {

    return new BusinessException(AuthErrorCode.REFRESH_TOKEN_INVALID);
  }
}
