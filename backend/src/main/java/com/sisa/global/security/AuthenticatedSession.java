package com.sisa.global.security;

import java.util.UUID;

/** Immutable session identity derived from a verified access token. */
public record AuthenticatedSession(Long userId, UUID sessionId, TenantContext tenantContext) {

  public AuthenticatedSession {

    if (userId == null || userId <= 0) {
      throw new IllegalArgumentException("User ID must be a positive integer.");
    }

    if (sessionId == null) {
      throw new IllegalArgumentException("Session ID must not be null.");
    }

    if (tenantContext == null) {
      throw new IllegalArgumentException("Tenant context must not be null.");
    }
  }

  @Override
  public String toString() {

    return "AuthenticatedSession[REDACTED]";
  }
}
