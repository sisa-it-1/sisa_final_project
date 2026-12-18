package com.sisa.domain.organization.dto.response;

import com.sisa.domain.organization.entity.InvitationStatus;
import java.time.Instant;

public record InvitationSummary(
    String id, String email, InvitationStatus status, boolean expired, Instant expiresAt) {}
