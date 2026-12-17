package com.sisa.domain.auth.token;

import com.sisa.global.security.TenantContext;
import java.util.Objects;

public record RotatedRefreshToken(
    long userId, IssuedRefreshToken refreshToken, TenantContext tenantContext) {

  public RotatedRefreshToken {

    if (userId <= 0) {

      throw new IllegalArgumentException("User ID must be a positive integer.");
    }

    Objects.requireNonNull(refreshToken, "Refresh token must not be null.");
    Objects.requireNonNull(tenantContext, "Tenant context must not be null.");
  }

  @Override
  public String toString() {

    return "RotatedRefreshToken[REDACTED]";
  }
}
