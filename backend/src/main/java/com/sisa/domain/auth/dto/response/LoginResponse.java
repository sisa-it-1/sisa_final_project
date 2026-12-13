package com.sisa.domain.auth.dto.response;

public record LoginResponse(
    String accessToken, String tokenType, long expiresIn, LoginUserResponse user) {

  @Override
  public String toString() {

    return "LoginResponse[REDACTED]";
  }
}
