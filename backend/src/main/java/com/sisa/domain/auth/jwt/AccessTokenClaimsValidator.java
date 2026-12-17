package com.sisa.domain.auth.jwt;

import com.sisa.domain.auth.config.JwtProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;

@RequiredArgsConstructor
public class AccessTokenClaimsValidator implements OAuth2TokenValidator<Jwt> {

  private static final String TOKEN_USE_CLAIM = "token_use";

  private static final String ACCESS_TOKEN_USE = "access";

  private static final OAuth2Error INVALID_TOKEN =
      new OAuth2Error("invalid_token", "Invalid access token.", null);

  private final JwtProperties properties;

  private final Clock clock;

  @Override
  public OAuth2TokenValidatorResult validate(Jwt token) {

    if (!hasValidHeaders(token)
        || !hasValidIssuer(token)
        || !hasValidAudience(token)
        || !hasValidSubject(token)
        || !hasValidTokenId(token)
        || !hasValidTokenUse(token)
        || !hasValidTimestamps(token)
        || !hasValidContext(token)) {

      return OAuth2TokenValidatorResult.failure(INVALID_TOKEN);
    }

    return OAuth2TokenValidatorResult.success();
  }

  private boolean hasValidContext(Jwt token) {

    try {

      AccessTokenContext.fromClaims(token.getClaims());

      return true;

    } catch (IllegalArgumentException exception) {

      return false;
    }
  }

  private boolean hasValidHeaders(Jwt token) {

    return "HS256".equals(token.getHeaders().get("alg"))
        && "JWT".equals(token.getHeaders().get("typ"));
  }

  private boolean hasValidIssuer(Jwt token) {

    return properties.issuer().equals(token.getClaims().get(JwtClaimNames.ISS));
  }

  private boolean hasValidAudience(Jwt token) {

    List<String> audience = token.getAudience();

    return audience != null && audience.contains(properties.audience());
  }

  private boolean hasValidSubject(Jwt token) {

    String subject = token.getSubject();

    if (subject == null || !subject.matches("[1-9][0-9]{0,18}")) {

      return false;
    }

    try {

      return Long.parseLong(subject) > 0;

    } catch (NumberFormatException exception) {

      return false;
    }
  }

  private boolean hasValidTokenId(Jwt token) {

    String tokenId = token.getId();

    if (tokenId == null || tokenId.isBlank()) {

      return false;
    }

    try {

      UUID uuid = UUID.fromString(tokenId);

      return uuid.toString().equals(tokenId);

    } catch (IllegalArgumentException exception) {

      return false;
    }
  }

  private boolean hasValidTokenUse(Jwt token) {

    return ACCESS_TOKEN_USE.equals(token.getClaims().get(TOKEN_USE_CLAIM));
  }

  private boolean hasValidTimestamps(Jwt token) {

    Instant issuedAt = token.getIssuedAt();

    Instant expiresAt = token.getExpiresAt();

    if (issuedAt == null || expiresAt == null) {

      return false;
    }

    Instant now = clock.instant();

    Duration clockSkew = properties.clockSkew();

    return expiresAt.isAfter(issuedAt)
        && !issuedAt.isAfter(now.plus(clockSkew))
        && expiresAt.isAfter(now.minus(clockSkew))
        && Duration.between(issuedAt, expiresAt).compareTo(properties.accessTokenTtl()) <= 0;
  }
}
