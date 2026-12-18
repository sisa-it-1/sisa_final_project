package com.sisa.domain.auth.google;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record GoogleIdentity(
    @NotBlank @Pattern(regexp = "[\\x21-\\x7E]{1,255}") String subject,
    @NotBlank @Email @Size(max = 254) @Pattern(regexp = "[\\x21-\\x7E]+") String email,
    @NotBlank @Size(max = 100) String displayName,
    @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]") String nonce) {

  @Override
  public String toString() {
    return "GoogleIdentity[REDACTED]";
  }
}
