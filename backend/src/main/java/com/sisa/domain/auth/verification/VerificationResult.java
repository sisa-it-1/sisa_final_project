package com.sisa.domain.auth.verification;

public enum VerificationResult {
  SUCCESS,
  INVALID_CODE,
  EXPIRED_OR_NOT_FOUND,
  ATTEMPTS_EXCEEDED
}
