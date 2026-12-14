package com.sisa.domain.auth.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth.refresh-token")
public record RefreshTokenProperties(@NotNull Duration ttl) {

  private static final Duration MINIMUM_TTL = Duration.ofSeconds(1);

  private static final Duration MAXIMUM_TTL = Duration.ofDays(7);

  @AssertTrue(message = "Refresh token TTL must be between 1 second and 7 days in whole seconds.") public boolean isTtlValid() {

    return ttl == null
        || (ttl.compareTo(MINIMUM_TTL) >= 0
            && ttl.compareTo(MAXIMUM_TTL) <= 0
            && ttl.getNano() == 0);
  }
}
