package com.sisa.domain.auth.error;

import com.sisa.global.error.BusinessException;
import lombok.Getter;

@Getter
public class AuthRateLimitExceededException extends BusinessException {

  private final long retryAfterSeconds;

  public AuthRateLimitExceededException(long retryAfterSeconds) {

    super(AuthErrorCode.RATE_LIMIT_EXCEEDED);

    if (retryAfterSeconds <= 0) {
      throw new IllegalArgumentException("Retry-After must be positive.");
    }

    this.retryAfterSeconds = retryAfterSeconds;
  }
}
