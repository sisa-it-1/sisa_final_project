package com.sisa.domain.auth.token;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.stereotype.Component;

@Component
public class RefreshTokenHasher {

  private static final String HASH_ALGORITHM = "SHA-256";

  private static final HexFormat HEX_FORMAT = HexFormat.of();

  public String hash(String token) {

    if (!RefreshTokenGenerator.isValidToken(token)) {

      throw new IllegalArgumentException("Invalid refresh token format.");
    }

    try {

      MessageDigest messageDigest = MessageDigest.getInstance(HASH_ALGORITHM);

      byte[] hashBytes = messageDigest.digest(token.getBytes(StandardCharsets.US_ASCII));

      return HEX_FORMAT.formatHex(hashBytes);

    } catch (NoSuchAlgorithmException exception) {

      throw new IllegalStateException("SHA-256 is unavailable.", exception);
    }
  }
}
