package com.sisa.domain.auth.token;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public class RefreshTokenGenerator {

  private static final int TOKEN_BYTE_LENGTH = 32;

  private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_-]{43}");

  private static final Base64.Encoder TOKEN_ENCODER = Base64.getUrlEncoder().withoutPadding();

  private static final Base64.Decoder TOKEN_DECODER = Base64.getUrlDecoder();

  private final SecureRandom secureRandom;

  public RefreshTokenGenerator(@Qualifier("refreshTokenSecureRandom") SecureRandom secureRandom) {

    this.secureRandom = secureRandom;
  }

  public String generate() {

    byte[] randomBytes = new byte[TOKEN_BYTE_LENGTH];

    secureRandom.nextBytes(randomBytes);

    return TOKEN_ENCODER.encodeToString(randomBytes);
  }

  public static boolean isValidToken(String token) {

    if (token == null || !TOKEN_PATTERN.matcher(token).matches()) {

      return false;
    }

    byte[] decodedBytes = TOKEN_DECODER.decode(token);

    return TOKEN_ENCODER.encodeToString(decodedBytes).equals(token);
  }
}
