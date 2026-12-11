package com.sisa.domain.auth.dto.response;

import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.domain.user.entity.UserStatus;

public record ResendVerificationResponse(
    Long userId,
    String email,
    UserStatus status,
    VerificationDeliveryStatus verificationDeliveryStatus) {}
