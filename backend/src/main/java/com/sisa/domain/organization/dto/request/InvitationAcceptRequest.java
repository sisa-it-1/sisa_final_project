package com.sisa.domain.organization.dto.request;

import jakarta.validation.constraints.NotBlank;

public record InvitationAcceptRequest(@NotBlank String token) {
  @Override
  public String toString() {
    return "InvitationAcceptRequest[REDACTED]";
  }
}
