package com.sisa.domain.auth.ratelimit;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AuthRateLimitEndpoint {
  SIGNUP("signup"),
  VERIFY_EMAIL("verify-email"),
  RESEND_VERIFICATION_CODE("resend-verification-code"),
  LOGIN("login"),
  REFRESH("refresh"),
  LOGOUT("logout");

  private final String key;
}
