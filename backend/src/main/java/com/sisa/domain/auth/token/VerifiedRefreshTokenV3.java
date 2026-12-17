package com.sisa.domain.auth.token;

import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record VerifiedRefreshTokenV3(
    long userId, UUID familyId, Instant issuedAt, Instant expiresAt, TenantContext tenantContext) {

  public VerifiedRefreshTokenV3 {

    if (userId <= 0) {

      throw new IllegalArgumentException("User ID must be positive.");
    }

    Objects.requireNonNull(familyId, "Token family ID must not be null.");

    Objects.requireNonNull(tenantContext, "Tenant context must not be null.");

    RefreshTokenLifetime.validate(issuedAt, expiresAt);
  }

  @Override
  public String toString() {

    return "VerifiedRefreshTokenV3[REDACTED]";
  }
}
