package com.sisa.domain.auth.token;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

final class RefreshTokenLifetime {

  private static final Duration MAXIMUM_TTL = Duration.ofDays(7);

  private static final Instant MAXIMUM_SUPPORTED_TIME = Instant.ofEpochMilli(253402300799999L);

  private RefreshTokenLifetime() {}

  static Duration validate(Instant issuedAt, Instant expiresAt) {

    validateTimestamp(issuedAt);
    validateTimestamp(expiresAt);

    Duration ttl = Duration.between(issuedAt, expiresAt);

    if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(MAXIMUM_TTL) > 0) {

      throw new IllegalArgumentException("Refresh token lifetime is outside the supported range.");
    }

    return ttl;
  }

  static boolean contains(Instant issuedAt, Instant expiresAt, Instant now) {

    Objects.requireNonNull(now, "Current time must not be null.");

    return !now.isBefore(issuedAt) && now.isBefore(expiresAt);
  }

  private static void validateTimestamp(Instant timestamp) {

    Objects.requireNonNull(timestamp, "Timestamp must not be null.");

    if (timestamp.isBefore(Instant.EPOCH) || timestamp.isAfter(MAXIMUM_SUPPORTED_TIME)) {

      throw new IllegalArgumentException("Timestamp is outside the supported range.");
    }

    if (timestamp.getNano() % 1_000_000 != 0) {

      throw new IllegalArgumentException("Timestamp must have millisecond precision.");
    }
  }
}
