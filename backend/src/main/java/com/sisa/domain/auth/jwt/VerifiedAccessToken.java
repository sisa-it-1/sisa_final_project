package com.sisa.domain.auth.jwt;

import java.time.Instant;
import java.util.Objects;

public record VerifiedAccessToken(
    Long userId, String tokenId, Instant issuedAt, Instant expiresAt, AccessTokenContext context) {

  public VerifiedAccessToken {

    Objects.requireNonNull(context, "Access token context must not be null.");
  }

  @Override
  public String toString() {

    return "VerifiedAccessToken[REDACTED]";
  }
}
