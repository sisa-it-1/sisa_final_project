package com.sisa.domain.auth.token;

import com.sisa.global.security.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

public record RefreshTokenV3FamilyMetadata(
    long userId,
    UUID familyId,
    RefreshTokenFamilyStatus status,
    String currentTokenHash,
    Instant createdAt,
    Instant expiresAt,
    TenantContext tenantContext) {

  private static final Pattern HASH_PATTERN = Pattern.compile("[0-9a-f]{64}");

  public RefreshTokenV3FamilyMetadata {

    if (userId <= 0) {

      throw new IllegalArgumentException("User ID must be positive.");
    }

    Objects.requireNonNull(familyId, "Token family ID must not be null.");

    Objects.requireNonNull(status, "Token family status must not be null.");

    Objects.requireNonNull(tenantContext, "Tenant context must not be null.");

    if (currentTokenHash == null || !HASH_PATTERN.matcher(currentTokenHash).matches()) {

      throw new IllegalArgumentException(
          "Current token hash must contain 64 lowercase hexadecimal characters.");
    }

    Duration ttl = RefreshTokenLifetime.validate(createdAt, expiresAt);

    if (ttl.getNano() != 0) {

      throw new IllegalArgumentException("Token family lifetime must be in whole seconds.");
    }
  }

  public Duration ttl() {

    return Duration.between(createdAt, expiresAt);
  }

  public boolean isActiveAt(Instant now) {

    Objects.requireNonNull(now, "Current time must not be null.");

    return status == RefreshTokenFamilyStatus.ACTIVE
        && RefreshTokenLifetime.contains(createdAt, expiresAt, now);
  }

  @Override
  public String toString() {

    return "RefreshTokenV3FamilyMetadata[status="
        + status
        + ", currentTokenHash=REDACTED"
        + ", createdAt="
        + createdAt
        + ", expiresAt="
        + expiresAt
        + "]";
  }
}
