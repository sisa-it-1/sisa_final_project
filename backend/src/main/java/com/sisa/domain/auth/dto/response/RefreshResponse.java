package com.sisa.domain.auth.dto.response;

public record RefreshResponse(
    String accessToken, String tokenType, long expiresIn, LoginUserResponse user) {

  @Override
  public String toString() {

    return "RefreshResponse[REDACTED]";
  }
}
