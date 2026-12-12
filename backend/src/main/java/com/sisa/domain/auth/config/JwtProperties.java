package com.sisa.domain.auth.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import java.util.Base64;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth.jwt")
public record JwtProperties(
    @NotBlank String secret,
    @NotBlank @Pattern(regexp = "\\S+") String issuer,
    @NotBlank @Pattern(regexp = "\\S+") String audience,
    @NotNull Duration accessTokenTtl,
    @NotNull Duration clockSkew) {

  private static final int MINIMUM_KEY_LENGTH = 32;

  private static final Duration MINIMUM_ACCESS_TOKEN_TTL = Duration.ofSeconds(1);

  private static final Duration MAXIMUM_ACCESS_TOKEN_TTL = Duration.ofHours(1);

  private static final Duration MAXIMUM_CLOCK_SKEW = Duration.ofMinutes(1);

  @AssertTrue(message = "JWT secret must be valid Base64 and contain at least 32 bytes.") public boolean isSecretValid() {

    if (secret == null || secret.isBlank()) {
      return false;
    }

    try {

      return Base64.getDecoder().decode(secret).length >= MINIMUM_KEY_LENGTH;

    } catch (IllegalArgumentException exception) {

      return false;
    }
  }

  @AssertTrue(message = "Access token TTL must be between 1 second and 1 hour in whole seconds.") public boolean isAccessTokenTtlValid() {

    return accessTokenTtl == null
        || (accessTokenTtl.compareTo(MINIMUM_ACCESS_TOKEN_TTL) >= 0
            && accessTokenTtl.compareTo(MAXIMUM_ACCESS_TOKEN_TTL) <= 0
            && accessTokenTtl.getNano() == 0);
  }

  @AssertTrue(message = "JWT clock skew must be between 0 and 60 seconds in whole seconds.") public boolean isClockSkewValid() {

    return clockSkew == null
        || (!clockSkew.isNegative()
            && clockSkew.compareTo(MAXIMUM_CLOCK_SKEW) <= 0
            && clockSkew.getNano() == 0);
  }

  @AssertTrue(message = "JWT clock skew must be shorter than the access token TTL.") public boolean isClockSkewShorterThanTtl() {

    return accessTokenTtl == null || clockSkew == null || clockSkew.compareTo(accessTokenTtl) < 0;
  }

  @Override
  public String toString() {

    return "JwtProperties[secret=REDACTED"
        + ", issuer="
        + issuer
        + ", audience="
        + audience
        + ", accessTokenTtl="
        + accessTokenTtl
        + ", clockSkew="
        + clockSkew
        + "]";
  }
}
