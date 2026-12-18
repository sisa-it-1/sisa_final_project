package com.sisa.domain.auth.repository;

public enum TenantContextChangeStatus {
  ROTATED,
  INVALID,
  EXPIRED,
  REVOKED,
  REUSE_DETECTED,
  TOKEN_COLLISION,
  CONTEXT_CONFLICT
}
