package com.sisa.domain.auth.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth.google")
public record GoogleAuthProperties(
    @NotNull Boolean enabled,
    String clientId,
    @NotNull Duration connectTimeout,
    @NotNull Duration readTimeout) {

  @AssertTrue(message = "Google Client ID must be valid when Google authentication is enabled.") public boolean isClientIdValid() {
    if (!Boolean.TRUE.equals(enabled) && (clientId == null || clientId.isEmpty())) {
      return true;
    }
    return clientId != null
        && clientId.length() <= 255
        && clientId.matches("[A-Za-z0-9-]+\\.apps\\.googleusercontent\\.com");
  }

  @AssertTrue(message = "Google connection and read timeouts must be between 1 and 10 seconds.") public boolean isTimeoutValid() {
    return validTimeout(connectTimeout) && validTimeout(readTimeout);
  }

  private static boolean validTimeout(Duration value) {
    return value != null
        && value.compareTo(Duration.ofSeconds(1)) >= 0
        && value.compareTo(Duration.ofSeconds(10)) <= 0
        && value.getNano() == 0;
  }
}
