package com.sisa.domain.auth.google;

import org.springframework.http.ResponseCookie;

public record GoogleChallenge(String nonce, long expiresIn, ResponseCookie cookie) {

  @Override
  public String toString() {

    return "GoogleChallenge[REDACTED]";
  }
}
