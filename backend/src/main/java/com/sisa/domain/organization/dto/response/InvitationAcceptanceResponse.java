package com.sisa.domain.organization.dto.response;

import com.sisa.domain.organization.entity.InvitationStatus;

public record InvitationAcceptanceResponse(
    String tenantId, String membershipId, String branchId, InvitationStatus status) {}
