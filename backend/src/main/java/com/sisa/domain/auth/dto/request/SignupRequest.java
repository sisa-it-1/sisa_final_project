package com.sisa.domain.auth.dto.request;

import com.sisa.domain.auth.validation.ValidPassword;
import com.sisa.domain.user.entity.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SignupRequest(
    @NotBlank @Email @Size(max = 254) @Pattern(regexp = "^[\\x21-\\x7E]+$") String email,
    @NotBlank @ValidPassword String password,
    @NotBlank @Size(max = 100) String displayName) {

  public SignupRequest {
    if (email != null) {
      email = User.normalizeEmail(email);
    }

    if (displayName != null) {
      displayName = displayName.strip();
    }
  }

  @Override
  public String toString() {
    return "SignupRequest[REDACTED]";
  }
}
