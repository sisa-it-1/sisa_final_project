package com.sisa.domain.auth.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GoogleLoginRequest(@NotBlank @Size(max = 8192) String credential) {

  @Override
  public String toString() {

    return "GoogleLoginRequest[REDACTED]";
  }
}
