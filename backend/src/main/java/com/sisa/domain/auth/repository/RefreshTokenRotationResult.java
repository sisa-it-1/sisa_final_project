package com.sisa.domain.auth.repository;

import com.sisa.domain.auth.token.RefreshTokenRotationStatus;
import com.sisa.domain.auth.token.VerifiedRefreshToken;
import java.util.Objects;
import java.util.Optional;

public record RefreshTokenRotationResult(
    RefreshTokenRotationStatus status, Optional<VerifiedRefreshToken> token) {

  public RefreshTokenRotationResult {
    Objects.requireNonNull(status, "Rotation status must not be null.");
    Objects.requireNonNull(token, "Rotation token result must not be null.");
    if ((status == RefreshTokenRotationStatus.ROTATED) != token.isPresent()) {
      throw new IllegalArgumentException("Invalid refresh token rotation result.");
    }
  }
}
