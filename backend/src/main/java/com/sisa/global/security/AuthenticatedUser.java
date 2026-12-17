package com.sisa.global.security;

import com.sisa.domain.user.entity.UserStatus;
import java.security.Principal;
import org.springframework.security.access.AccessDeniedException;

public record AuthenticatedUser(
    Long userId, String email, String displayName, UserStatus status, TenantContext tenantContext)
    implements Principal {

  public AuthenticatedUser {

    if (userId == null || userId <= 0) {

      throw new IllegalArgumentException("User ID must be a positive integer.");
    }

    if (email == null || email.isBlank()) {

      throw new IllegalArgumentException("Email must not be blank.");
    }

    if (displayName == null || displayName.isBlank()) {

      throw new IllegalArgumentException("Display name must not be blank.");
    }

    if (status != UserStatus.ACTIVE) {

      throw new IllegalArgumentException("Authenticated user must be active.");
    }

    if (tenantContext == null) {

      throw new IllegalArgumentException("Tenant context must not be null.");
    }
  }

  public AuthenticatedUser(Long userId, String email, String displayName, UserStatus status) {

    this(userId, email, displayName, status, TenantContext.account());
  }

  public AuthScope scope() {

    return tenantContext.scope();
  }

  public Long tenantId() {

    return tenantContext.tenantId();
  }

  public Long requireTenantId() {

    if (scope() != AuthScope.TENANT) {

      throw new AccessDeniedException("TENANT scope is required.");
    }

    return tenantId();
  }

  public void requireAccountScope() {

    if (scope() != AuthScope.ACCOUNT) {

      throw new AccessDeniedException("ACCOUNT scope is required.");
    }
  }

  @Override
  public String getName() {

    return userId.toString();
  }

  @Override
  public String toString() {

    return "AuthenticatedUser[REDACTED]";
  }
}
