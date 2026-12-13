package com.sisa.domain.auth.token;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public record IssuedRefreshToken(
    String tokenValue, UUID familyId, Instant issuedAt, Instant expiresAt) {

  public long expiresInSeconds() {

    return Duration.between(issuedAt, expiresAt).toSeconds();
  }

  @Override
  public String toString() {

    return "IssuedRefreshToken[tokenValue=REDACTED"
        + ", familyId="
        + familyId
        + ", issuedAt="
        + issuedAt
        + ", expiresAt="
        + expiresAt
        + "]";
  }
}
