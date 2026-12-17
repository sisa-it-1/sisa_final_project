package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.token.RefreshTokenRotationStatus;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import java.util.Objects;
import java.util.Optional;

public record RefreshTokenV3RotationResult(
    RefreshTokenRotationStatus status, Optional<VerifiedRefreshTokenV3> token) {

  public RefreshTokenV3RotationResult {
    Objects.requireNonNull(status, "Rotation status must not be null.");
    Objects.requireNonNull(token, "Rotation token result must not be null.");
    if ((status == RefreshTokenRotationStatus.ROTATED) != token.isPresent()) {
      throw new IllegalArgumentException("Invalid refresh token rotation result.");
    }
  }
}
