package com.sisa.domain.auth.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth.email-verification")
public record EmailVerificationProperties(
    @NotNull Duration ttl, @Min(1) int maxAttempts, @NotBlank String hmacSecret) {

  @Override
  public String toString() {
    return "EmailVerificationProperties[ttl="
        + ttl
        + ", maxAttempts="
        + maxAttempts
        + ", hmacSecret=REDACTED]";
  }
}
