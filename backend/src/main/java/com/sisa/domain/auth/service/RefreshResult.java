package com.sisa.domain.auth.service;

import com.sisa.domain.auth.dto.response.RefreshResponse;
import org.springframework.http.ResponseCookie;

public record RefreshResult(RefreshResponse response, ResponseCookie refreshTokenCookie) {

  @Override
  public String toString() {

    return "RefreshResult[REDACTED]";
  }
}
