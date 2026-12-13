package com.sisa.domain.auth.jwt;

import java.time.Instant;

public record VerifiedAccessToken(
    Long userId, String tokenId, Instant issuedAt, Instant expiresAt) {}
