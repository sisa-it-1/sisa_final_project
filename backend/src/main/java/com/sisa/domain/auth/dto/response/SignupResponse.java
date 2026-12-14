package com.sisa.domain.auth.dto.response;

import com.sisa.domain.auth.verification.VerificationDeliveryStatus;
import com.sisa.domain.user.entity.UserStatus;

public record SignupResponse(
    Long userId,
    String email,
    String displayName,
    UserStatus status,
    VerificationDeliveryStatus verificationDeliveryStatus) {}
