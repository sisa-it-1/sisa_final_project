package com.sisa.domain.auth.google;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.stereotype.Component;

@Component
public class GoogleChallengeSecrets {

  private final SecureRandom random = new SecureRandom();

  public String generate() {

    byte[] bytes = new byte[32];

    random.nextBytes(bytes);

    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public static boolean isValid(String value) {

    return value != null && value.matches("[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]");
  }

  public String hash(String value) {

    if (!isValid(value)) {

      throw new IllegalArgumentException("Invalid challenge secret format.");
    }

    try {

      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(value.getBytes(StandardCharsets.US_ASCII)));

    } catch (NoSuchAlgorithmException exception) {

      throw new IllegalStateException("SHA-256 is unavailable.", exception);
    }
  }
}
