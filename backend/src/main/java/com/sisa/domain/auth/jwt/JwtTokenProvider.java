package com.sisa.domain.auth.jwt;

import com.sisa.domain.auth.config.JwtProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
public class JwtTokenProvider {

  private static final String TOKEN_USE_CLAIM = "token_use";

  private static final String ACCESS_TOKEN_USE = "access";

  private final JwtEncoder jwtEncoder;

  private final JwtProperties properties;

  private final Clock clock;

  public JwtTokenProvider(
      @Qualifier("jwtEncoder") JwtEncoder jwtEncoder,
      JwtProperties properties,
      @Qualifier("jwtClock") Clock clock) {

    this.jwtEncoder = jwtEncoder;
    this.properties = properties;
    this.clock = clock;
  }

  public IssuedAccessToken issueAccessToken(Long userId) {

    validateUserId(userId);

    Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);

    Instant expiresAt = issuedAt.plus(properties.accessTokenTtl());

    JwsHeader header = createHeader();

    JwtClaimsSet claims = createClaims(userId, issuedAt, expiresAt);

    Jwt jwt = jwtEncoder.encode(JwtEncoderParameters.from(header, claims));

    return new IssuedAccessToken(jwt.getTokenValue(), issuedAt, expiresAt);
  }

  private static JwsHeader createHeader() {

    return JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
  }

  private JwtClaimsSet createClaims(Long userId, Instant issuedAt, Instant expiresAt) {

    return JwtClaimsSet.builder()
        .issuer(properties.issuer())
        .audience(List.of(properties.audience()))
        .subject(userId.toString())
        .issuedAt(issuedAt)
        .expiresAt(expiresAt)
        .id(UUID.randomUUID().toString())
        .claim(TOKEN_USE_CLAIM, ACCESS_TOKEN_USE)
        .build();
  }

  private static void validateUserId(Long userId) {

    if (userId == null || userId <= 0) {

      throw new IllegalArgumentException("User ID must be a positive integer.");
    }
  }
}
