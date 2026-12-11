package com.sisa.domain.auth.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth.email-verification")
public record EmailVerificationProperties(
    @NotNull Duration ttl,
    @Min(1) int maxAttempts,
    @NotBlank String hmacSecret,
    @NotNull Duration resendCooldown,
    @NotNull Duration resendWindow,
    @Min(1) int maxResends) {

  @AssertTrue(message = "Email verification TTL must be at least 1 millisecond.") public boolean isTtlValid() {
    return ttl == null || ttl.compareTo(Duration.ofMillis(1)) >= 0;
  }

  @AssertTrue(message = "Verification resend cooldown must be at least 1 millisecond.") public boolean isResendCooldownValid() {
    return resendCooldown == null || resendCooldown.compareTo(Duration.ofMillis(1)) >= 0;
  }

  @AssertTrue(message = "Verification resend window must be at least 1 millisecond.") public boolean isResendWindowValid() {
    return resendWindow == null || resendWindow.compareTo(Duration.ofMillis(1)) >= 0;
  }

  @Override
  public String toString() {
    return "EmailVerificationProperties[ttl="
        + ttl
        + ", maxAttempts="
        + maxAttempts
        + ", hmacSecret=REDACTED"
        + ", resendCooldown="
        + resendCooldown
        + ", resendWindow="
        + resendWindow
        + ", maxResends="
        + maxResends
        + "]";
  }
}
