package com.sisa.domain.auth.dto.request;

import com.sisa.domain.auth.validation.ValidPassword;
import com.sisa.domain.user.entity.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record VerifyEmailRequest(
    @NotBlank @Email @Size(max = 254) @Pattern(regexp = "^[\\x21-\\x7E]+$") String email,
    @NotBlank @ValidPassword String password,
    @NotBlank @Pattern(regexp = "^[0-9]{6}$") String code) {

  public VerifyEmailRequest {
    if (email != null) {
      email = User.normalizeEmail(email);
    }
  }

  @Override
  public String toString() {
    return "VerifyEmailRequest[REDACTED]";
  }
}
