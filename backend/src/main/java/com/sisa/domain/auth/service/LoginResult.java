package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.response.LoginResponse;
import org.springframework.http.ResponseCookie;

public record LoginResult(LoginResponse response, ResponseCookie refreshTokenCookie) {

  @Override
  public String toString() {

    return "LoginResult[REDACTED]";
  }
}
