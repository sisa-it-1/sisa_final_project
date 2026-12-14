package com.sisa.domain.auth.token;

public enum RefreshTokenRotationStatus {
  ROTATED,
  INVALID,
  EXPIRED,
  REVOKED,
  REUSE_DETECTED,
  TOKEN_COLLISION
}
