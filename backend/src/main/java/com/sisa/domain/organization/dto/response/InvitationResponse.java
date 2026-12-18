package com.sisa.domain.organization.dto.response;

import com.sisa.domain.organization.entity.InvitationStatus;
import java.time.Instant;

public record InvitationResponse(
    String id, InvitationStatus status, Instant expiresAt, String inviteUrl) {

  @Override
  public String toString() {
    return "InvitationResponse[id=" + id + ", status=" + status + ", expiresAt=" + expiresAt + "]";
  }
}
