package com.sisa.domain.auth.ratelimit;

import com.sisa.domain.auth.config.AuthRateLimitProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class RateLimitIdentifierHasher {

  private static final String ALGORITHM = "HmacSHA256";

  private static final String PURPOSE = "auth-rate-limit:v1:";

  private static final int MINIMUM_KEY_LENGTH = 32;

  private final SecretKeySpec secretKey;

  public RateLimitIdentifierHasher(AuthRateLimitProperties properties) {

    byte[] decodedKey;

    try {
      decodedKey = Base64.getDecoder().decode(properties.hmacSecret());

    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("Rate limit HMAC secret must be valid Base64.");
    }

    if (decodedKey.length < MINIMUM_KEY_LENGTH) {
      throw new IllegalArgumentException("Rate limit HMAC secret must be at least 32 bytes.");
    }

    this.secretKey = new SecretKeySpec(decodedKey, ALGORITHM);
  }

  public String hash(
      AuthRateLimitEndpoint endpoint, RateLimitScope scope, String normalizedIdentifier) {

    Objects.requireNonNull(endpoint, "Endpoint must not be null.");
    Objects.requireNonNull(scope, "Scope must not be null.");

    if (normalizedIdentifier == null || normalizedIdentifier.isBlank()) {
      throw new IllegalArgumentException("Rate limit identifier must not be blank.");
    }

    String message =
        PURPOSE + endpoint.getKey() + ":" + scope.getKey() + ":" + normalizedIdentifier;

    try {
      Mac mac = Mac.getInstance(ALGORITHM);

      mac.init(secretKey);

      byte[] result = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));

      return HexFormat.of().formatHex(result);

    } catch (GeneralSecurityException exception) {

      throw new IllegalStateException("Failed to calculate rate limit identifier HMAC.", exception);
    }
  }
}
