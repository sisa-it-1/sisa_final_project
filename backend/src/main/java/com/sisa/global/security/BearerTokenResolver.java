package com.sisa.global.security;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Enumeration;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

@Component
public class BearerTokenResolver {

  private static final String BEARER_SCHEME = "Bearer";

  private static final int MAX_TOKEN_LENGTH = 4096;

  private static final int MAX_HEADER_LENGTH = 8192;

  private static final Pattern JWT_PATTERN =
      Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

  public Optional<String> resolve(HttpServletRequest request) {

    Enumeration<String> headers = request.getHeaders(HttpHeaders.AUTHORIZATION);

    if (headers == null) {

      throw invalidToken();
    }

    if (!headers.hasMoreElements()) {

      return Optional.empty();
    }

    String header = headers.nextElement();

    if (headers.hasMoreElements()) {

      throw invalidToken();
    }

    if (header == null
        || header.length() > MAX_HEADER_LENGTH
        || header.length() <= BEARER_SCHEME.length()) {

      throw invalidToken();
    }

    if (!header.regionMatches(true, 0, BEARER_SCHEME, 0, BEARER_SCHEME.length())
        || header.charAt(BEARER_SCHEME.length()) != ' ') {

      throw invalidToken();
    }

    int tokenStart = BEARER_SCHEME.length();

    while (tokenStart < header.length() && header.charAt(tokenStart) == ' ') {

      tokenStart++;
    }

    int tokenLength = header.length() - tokenStart;

    if (tokenLength == 0 || tokenLength > MAX_TOKEN_LENGTH) {

      throw invalidToken();
    }

    String token = header.substring(tokenStart);

    if (!JWT_PATTERN.matcher(token).matches()) {

      throw invalidToken();
    }

    return Optional.of(token);
  }

  private static BusinessException invalidToken() {

    return new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID);
  }
}
