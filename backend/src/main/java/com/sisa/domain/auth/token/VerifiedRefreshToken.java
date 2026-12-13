package com.sisa.domain.auth.token;

import java.time.Instant;
import java.util.UUID;

public record VerifiedRefreshToken(
    long userId, UUID familyId, Instant issuedAt, Instant expiresAt) {}
