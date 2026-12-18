package com.sisa.domain.auth.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth.rate-limit")
public record AuthRateLimitProperties(
    @NotBlank String hmacSecret,
    List<@NotBlank String> trustedProxies,
    @NotNull @Valid EndpointPolicy signup,
    @NotNull @Valid EndpointPolicy verifyEmail,
    @NotNull @Valid EndpointPolicy resendVerificationCode,
    @NotNull @Valid EndpointPolicy login,
    @NotNull @Valid IpOnlyEndpointPolicy googleChallenge,
    @NotNull @Valid IpOnlyEndpointPolicy googleLogin,
    @NotNull @Valid IpOnlyEndpointPolicy refresh,
    @NotNull @Valid IpOnlyEndpointPolicy logout,
    @NotNull @Valid IpOnlyEndpointPolicy tenantContext) {

  private static final int MINIMUM_KEY_LENGTH = 32;

  private static final Duration MINIMUM_WINDOW = Duration.ofMillis(1);

  private static final Duration MAXIMUM_WINDOW = Duration.ofMillis(9_007_199_254_740_991L);

  public AuthRateLimitProperties {

    trustedProxies = trustedProxies == null ? List.of() : List.copyOf(trustedProxies);
  }

  @AssertTrue(
      message = "Rate limit HMAC secret must be valid Base64 " + "and contain at least 32 bytes.")
  public boolean isHmacSecretValid() {

    if (hmacSecret == null || hmacSecret.isBlank()) {

      return false;
    }

    try {

      return Base64.getDecoder().decode(hmacSecret).length >= MINIMUM_KEY_LENGTH;

    } catch (IllegalArgumentException exception) {

      return false;
    }
  }

  public record EndpointPolicy(@NotNull @Valid LimitPolicy ip, @NotNull @Valid LimitPolicy email) {}

  public record IpOnlyEndpointPolicy(@NotNull @Valid LimitPolicy ip) {}

  public record LimitPolicy(@Min(1) int maxRequests, @NotNull Duration window) {

    @AssertTrue(message = "Rate limit window must be within " + "the supported millisecond range.") public boolean isWindowValid() {

      return window == null
          || (window.compareTo(MINIMUM_WINDOW) >= 0
              && window.compareTo(MAXIMUM_WINDOW) <= 0
              && window.getNano() % 1_000_000 == 0);
    }
  }

  @Override
  public String toString() {

    return "AuthRateLimitProperties[hmacSecret=REDACTED"
        + ", trustedProxies="
        + trustedProxies
        + ", signup="
        + signup
        + ", verifyEmail="
        + verifyEmail
        + ", resendVerificationCode="
        + resendVerificationCode
        + ", login="
        + login
        + ", googleChallenge="
        + googleChallenge
        + ", googleLogin="
        + googleLogin
        + ", refresh="
        + refresh
        + ", logout="
        + logout
        + ", tenantContext="
        + tenantContext
        + "]";
  }
}
