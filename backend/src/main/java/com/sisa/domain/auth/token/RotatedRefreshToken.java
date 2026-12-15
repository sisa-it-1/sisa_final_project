package com.sisa.domain.auth.token;

import java.util.Objects;

public record RotatedRefreshToken(long userId, IssuedRefreshToken refreshToken) {

  public RotatedRefreshToken {

    if (userId <= 0) {

      throw new IllegalArgumentException("User ID must be a positive integer.");
    }

    Objects.requireNonNull(refreshToken, "Refresh token must not be null.");
  }

  @Override
  public String toString() {

    return "RotatedRefreshToken[REDACTED]";
  }
}
