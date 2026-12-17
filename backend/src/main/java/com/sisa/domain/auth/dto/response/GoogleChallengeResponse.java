package com.sisa.domain.auth.dto.response;

public record GoogleChallengeResponse(String nonce, long expiresIn) {

  @Override
  public String toString() {

    return "GoogleChallengeResponse[REDACTED]";
  }
}
