package com.sisa.domain.auth.jwt;

import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class JwtTokenProvider {

  private static final String TOKEN_USE_CLAIM = "token_use";

  private static final String ACCESS_TOKEN_USE = "access";

  private final JwtEncoder jwtEncoder;
  private final JwtDecoder jwtDecoder;
  private final JwtProperties properties;
  private final Clock clock;

  public JwtTokenProvider(
      @Qualifier("jwtEncoder") JwtEncoder jwtEncoder,
      @Qualifier("jwtDecoder") JwtDecoder jwtDecoder,
      JwtProperties properties,
      @Qualifier("jwtClock") Clock clock) {

    this.jwtEncoder = jwtEncoder;
    this.jwtDecoder = jwtDecoder;
    this.properties = properties;
    this.clock = clock;
  }

  public IssuedAccessToken issueAccessToken(Long userId, AccessTokenContext context) {

    validateUserId(userId);

    if (context == null) {

      throw new IllegalArgumentException("Access token context must not be null.");
    }

    Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);

    Instant expiresAt = issuedAt.plus(properties.accessTokenTtl());

    JwsHeader header = createHeader();

    JwtClaimsSet claims = createClaims(userId, issuedAt, expiresAt, context);

    Jwt jwt = jwtEncoder.encode(JwtEncoderParameters.from(header, claims));

    return new IssuedAccessToken(jwt.getTokenValue(), issuedAt, expiresAt);
  }

  public VerifiedAccessToken verifyAccessToken(String tokenValue) {

    if (tokenValue == null || tokenValue.isBlank()) {

      throw new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID);
    }

    try {

      Jwt jwt = jwtDecoder.decode(tokenValue);

      AccessTokenContext context = AccessTokenContext.fromClaims(jwt.getClaims());

      return new VerifiedAccessToken(
          Long.valueOf(jwt.getSubject()),
          jwt.getId(),
          jwt.getIssuedAt(),
          jwt.getExpiresAt(),
          context);

    } catch (BadJwtException exception) {

      throw new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID);

    } catch (RuntimeException exception) {

      log.error(
          "Unexpected access token validation failure. Exception type: {}",
          exception.getClass().getSimpleName());

      throw new BusinessException(AuthErrorCode.ACCESS_TOKEN_VALIDATION_FAILED);
    }
  }

  private static JwsHeader createHeader() {

    return JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
  }

  private JwtClaimsSet createClaims(
      Long userId, Instant issuedAt, Instant expiresAt, AccessTokenContext context) {

    JwtClaimsSet.Builder builder =
        JwtClaimsSet.builder()
            .issuer(properties.issuer())
            .audience(List.of(properties.audience()))
            .subject(userId.toString())
            .issuedAt(issuedAt)
            .expiresAt(expiresAt)
            .id(UUID.randomUUID().toString())
            .claim(TOKEN_USE_CLAIM, ACCESS_TOKEN_USE);

    return context.writeTo(builder).build();
  }

  private static void validateUserId(Long userId) {

    if (userId == null || userId <= 0) {

      throw new IllegalArgumentException("User ID must be a positive integer.");
    }
  }
}
