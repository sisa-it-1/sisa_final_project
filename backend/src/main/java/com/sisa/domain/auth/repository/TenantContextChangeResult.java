package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import java.util.Objects;
import java.util.Optional;

public record TenantContextChangeResult(
    TenantContextChangeStatus status, Optional<VerifiedRefreshTokenV3> token) {

  public TenantContextChangeResult {
    Objects.requireNonNull(status, "Context change status must not be null.");
    Objects.requireNonNull(token, "Context change token result must not be null.");
    if ((status == TenantContextChangeStatus.ROTATED) != token.isPresent()) {
      throw new IllegalArgumentException("Invalid tenant context change result.");
    }
  }
}
