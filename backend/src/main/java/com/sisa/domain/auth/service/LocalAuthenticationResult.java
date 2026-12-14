package com.sisa.domain.auth.service;

import com.sisa.domain.user.entity.UserStatus;

public record LocalAuthenticationResult(
    Long userId, String email, String displayName, UserStatus status) {

  @Override
  public String toString() {

    return "LocalAuthenticationResult[REDACTED]";
  }
}
