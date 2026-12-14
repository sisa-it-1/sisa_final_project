package com.sisa.domain.auth.jwt;

import java.time.Duration;
import java.time.Instant;

public record IssuedAccessToken(String tokenValue, Instant issuedAt, Instant expiresAt) {

  public long expiresInSeconds() {

    return Duration.between(issuedAt, expiresAt).toSeconds();
  }

  @Override
  public String toString() {

    return "IssuedAccessToken[tokenValue=REDACTED"
        + ", issuedAt="
        + issuedAt
        + ", expiresAt="
        + expiresAt
        + "]";
  }
}
