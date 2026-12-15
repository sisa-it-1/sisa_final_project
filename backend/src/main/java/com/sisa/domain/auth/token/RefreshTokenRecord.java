package com.sisa.domain.auth.token;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RefreshTokenRecord(
    UUID familyId, RefreshTokenState state, Instant issuedAt, Instant expiresAt) {

  public RefreshTokenRecord {

    Objects.requireNonNull(familyId, "Token family ID must not be null.");

    Objects.requireNonNull(state, "Refresh token state must not be null.");

    RefreshTokenLifetime.validate(issuedAt, expiresAt);
  }

  public Duration ttl() {

    return Duration.between(issuedAt, expiresAt);
  }

  public boolean isWithinLifetime(Instant now) {

    return RefreshTokenLifetime.contains(issuedAt, expiresAt, now);
  }
}
