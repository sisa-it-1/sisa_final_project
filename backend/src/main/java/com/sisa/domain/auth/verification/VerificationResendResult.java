package com.sisa.domain.auth.verification;

public enum VerificationResendResult {
  SUCCESS,
  DUPLICATE_CODE,
  COOLDOWN,
  LIMIT_EXCEEDED
}
