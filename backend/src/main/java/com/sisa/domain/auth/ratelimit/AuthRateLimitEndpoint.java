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
  GOOGLE_CHALLENGE("google-challenge"),
  GOOGLE_LOGIN("google-login"),
  REFRESH("refresh"),
  LOGOUT("logout"),
  TENANT_CONTEXT("tenant-context");

  private final String key;
}
