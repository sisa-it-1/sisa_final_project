package com.sisa.domain.auth.dto.response;

import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;

public record SignupResponse(Long userId, String email, String displayName, UserStatus status) {

  public static SignupResponse from(User user) {
    return new SignupResponse(
        user.getId(), user.getEmail(), user.getDisplayName(), user.getStatus());
  }
}
