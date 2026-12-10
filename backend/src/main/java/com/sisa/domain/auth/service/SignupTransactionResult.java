package com.sisa.domain.auth.service;

import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;

public record SignupTransactionResult(
    Long userId, String email, String displayName, UserStatus status) {

  public static SignupTransactionResult from(User user) {
    return new SignupTransactionResult(
        user.getId(), user.getEmail(), user.getDisplayName(), user.getStatus());
  }
}
