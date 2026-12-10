package com.sisa.domain.auth.verification;

import com.sisa.domain.auth.config.EmailVerificationProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class VerificationCodeHasher {

  private static final String ALGORITHM = "HmacSHA256";
  private static final String PURPOSE = "email-verification:v1:";
  private static final int MINIMUM_KEY_LENGTH = 32;

  private final SecretKeySpec secretKey;

  public VerificationCodeHasher(EmailVerificationProperties properties) {
    byte[] decodedKey;

    try {
      decodedKey = Base64.getDecoder().decode(properties.hmacSecret());
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException(
          "Email verification HMAC secret must be valid Base64.", exception);
    }

    if (decodedKey.length < MINIMUM_KEY_LENGTH) {
      throw new IllegalArgumentException(
          "Email verification HMAC secret must be at least 32 bytes.");
    }

    this.secretKey = new SecretKeySpec(decodedKey, ALGORITHM);
  }

  public String hash(long userId, String code) {
    if (userId <= 0) {
      throw new IllegalArgumentException("User ID must be positive.");
    }

    if (code == null || !code.matches("[0-9]{6}")) {
      throw new IllegalArgumentException("Verification code must contain exactly six digits.");
    }

    String message = PURPOSE + userId + ":" + code;

    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(secretKey);

      byte[] result = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));

      return HexFormat.of().formatHex(result);
    } catch (GeneralSecurityException exception) {
      throw new IllegalStateException("Failed to calculate verification code HMAC.", exception);
    }
  }
}
