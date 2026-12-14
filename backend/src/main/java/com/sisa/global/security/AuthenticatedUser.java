package com.sisa.global.security;

import com.sisa.domain.user.entity.UserStatus;
import java.security.Principal;

public record AuthenticatedUser(Long userId, String email, String displayName, UserStatus status)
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
