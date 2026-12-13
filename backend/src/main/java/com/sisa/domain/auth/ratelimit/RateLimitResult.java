package com.sisa.domain.auth.ratelimit;

public record RateLimitResult(boolean allowed, long retryAfterMillis) {

  public RateLimitResult {

    if (allowed && retryAfterMillis != 0) {
      throw new IllegalArgumentException("An allowed request must not have a retry delay.");
    }

    if (!allowed && retryAfterMillis <= 0) {
      throw new IllegalArgumentException("A rejected request must have a positive retry delay.");
    }
  }

  public static RateLimitResult permitted() {
    return new RateLimitResult(true, 0);
  }

  public static RateLimitResult rejected(long retryAfterMillis) {
    return new RateLimitResult(false, retryAfterMillis);
  }

  public long retryAfterSeconds() {

    if (allowed) {
      return 0;
    }

    return (retryAfterMillis - 1) / 1000 + 1;
  }
}
