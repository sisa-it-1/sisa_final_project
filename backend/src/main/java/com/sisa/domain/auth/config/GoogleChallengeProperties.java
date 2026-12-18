package com.sisa.domain.auth.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.auth.google.challenge")
public record GoogleChallengeProperties(@NotNull Duration ttl) {

  @AssertTrue(message = "Google challenge TTL must be between 1 and 300 whole seconds.") public boolean isTtlValid() {

    return ttl == null || isSupportedTtl(ttl);
  }

  public static boolean isSupportedTtl(Duration ttl) {

    return ttl != null
        && ttl.getNano() == 0
        && ttl.compareTo(Duration.ofSeconds(1)) >= 0
        && ttl.compareTo(Duration.ofMinutes(5)) <= 0;
  }
}
