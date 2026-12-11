package com.sisa.domain.auth.service;

import com.sisa.domain.user.entity.UserStatus;

public record ResendVerificationTransactionResult(
    Long userId, String email, UserStatus status, String verificationCode) {

  @Override
  public String toString() {
    return "ResendVerificationTransactionResult[REDACTED]";
  }
}
