package com.sisa.domain.auth.dto.response;

import com.sisa.domain.user.entity.UserStatus;
import java.time.LocalDateTime;

public record VerifyEmailResponse(
    Long userId, String email, UserStatus status, LocalDateTime emailVerifiedAt) {}
