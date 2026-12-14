package com.sisa.domain.auth.token;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RefreshTokenMetadata(
    long userId, UUID familyId, Instant issuedAt, Instant expiresAt) {

  private static final Duration MAXIMUM_TTL = Duration.ofDays(7);

  public RefreshTokenMetadata {

    if (userId <= 0) {

      throw new IllegalArgumentException("User ID must be positive.");
    }

    Objects.requireNonNull(familyId, "Token family ID must not be null.");

    Objects.requireNonNull(issuedAt, "Issued time must not be null.");

    Objects.requireNonNull(expiresAt, "Expiration time must not be null.");

    Duration ttl = Duration.between(issuedAt, expiresAt);

    if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(MAXIMUM_TTL) > 0 || ttl.getNano() != 0) {

      throw new IllegalArgumentException("Refresh token TTL is outside the supported range.");
    }
  }

  public Duration ttl() {

    return Duration.between(issuedAt, expiresAt);
  }
}
