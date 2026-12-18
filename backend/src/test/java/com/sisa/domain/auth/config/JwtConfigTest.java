package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;

@DisplayName("JWT署名・検証設定テスト")
class JwtConfigTest {

  private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  private static final String ISSUER = "tsunagu-work-test";

  private static final String AUDIENCE = "tsunagu-work-api-test";

  private static final Instant NOW = Instant.parse("2026-12-12T07:00:00Z");

  private static final Duration TTL = Duration.ofMinutes(15);

  private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private JwtConfig config;

  private JwtProperties properties;

  private JwtEncoder encoder;

  private JwtDecoder decoder;

  @BeforeEach
  void setUp() {

    config = new JwtConfig();

    properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, TTL, CLOCK_SKEW);

    SecretKey secretKey = config.jwtSecretKey(properties);

    encoder = config.jwtEncoder(secretKey);

    decoder = config.jwtDecoder(secretKey, properties, CLOCK);
  }

  @Test
  @DisplayName("UTCを基準とするClockを生成する")
  void createsUtcClock() {

    Clock clock = config.jwtClock();

    assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
  }

  @Test
  @DisplayName("Base64秘密鍵からHS256用の鍵を生成する")
  void createsHmacSecretKey() {

    SecretKey secretKey = config.jwtSecretKey(properties);

    assertThat(secretKey.getAlgorithm()).isEqualTo("HmacSHA256");

    assertThat(secretKey.getEncoded()).containsExactly(Base64.getDecoder().decode(SECRET));

    assertThat(secretKey.getEncoded()).hasSize(32);
  }

  @Test
  @DisplayName("HS256で署名されたJWTを正常に検証する")
  void encodesAndDecodesValidJwt() {

    String token = encode(validClaims().build());

    Jwt decoded = decoder.decode(token);

    assertThat(decoded.getSubject()).isEqualTo("1");

    assertThat(decoded.getAudience()).containsExactly(AUDIENCE);

    assertThat(decoded.getClaimAsString("iss")).isEqualTo(ISSUER);

    assertThat(decoded.getIssuedAt()).isEqualTo(NOW);

    assertThat(decoded.getExpiresAt()).isEqualTo(NOW.plus(TTL));

    assertThat(decoded.getHeaders()).containsEntry("alg", "HS256").containsEntry("typ", "JWT");

    assertThat(decoded.getClaimAsString("token_use")).isEqualTo("access");
  }

  @Test
  @DisplayName("異なる秘密鍵で署名されたJWTを拒否する")
  void rejectsTokenSignedWithDifferentKey() {

    String otherSecret = Base64.getEncoder().encodeToString(new byte[32]);

    JwtProperties otherProperties =
        new JwtProperties(otherSecret, ISSUER, AUDIENCE, TTL, CLOCK_SKEW);

    JwtEncoder otherEncoder = config.jwtEncoder(config.jwtSecretKey(otherProperties));

    String token =
        otherEncoder
            .encode(JwtEncoderParameters.from(accessTokenHeader(), validClaims().build()))
            .getTokenValue();

    assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
  }

  @Test
  @DisplayName("Issuerが一致しないJWTを拒否する")
  void rejectsInvalidIssuer() {

    String token = encode(validClaims().issuer("another-issuer").build());

    assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
  }

  @Test
  @DisplayName("Audienceが一致しないJWTを拒否する")
  void rejectsInvalidAudience() {

    String token = encode(validClaims().audience(List.of("another-api")).build());

    assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
  }

  @Test
  @DisplayName("Clock Skewを超えて期限切れとなったJWTを拒否する")
  void rejectsExpiredJwt() {

    Instant expiresAt = NOW.minusSeconds(31);

    String token =
        encode(validClaims().issuedAt(expiresAt.minus(TTL)).expiresAt(expiresAt).build());

    assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
  }

  @Test
  @DisplayName("Clock Skewの範囲内のJWTは許可される")
  void acceptsJwtWithinClockSkew() {

    Instant expiresAt = NOW.minusSeconds(29);

    String token =
        encode(validClaims().issuedAt(expiresAt.minus(TTL)).expiresAt(expiresAt).build());

    Jwt decoded = decoder.decode(token);

    assertThat(decoded.getSubject()).isEqualTo("1");
  }

  @Test
  @DisplayName("Clock Skewの満了境界に達したJWTを拒否する")
  void rejectsJwtAtExpirationBoundary() {

    Instant expiresAt = NOW.minus(CLOCK_SKEW);

    String token =
        encode(validClaims().issuedAt(expiresAt.minus(TTL)).expiresAt(expiresAt).build());

    assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
  }

  @Test
  @DisplayName("Access Token以外の用途を持つJWTを拒否する")
  void rejectsInvalidTokenUse() {

    String token = encode(validClaims().claim("token_use", "refresh").build());

    assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
  }

  @Test
  @DisplayName("発行日時が存在しないJWTを拒否する")
  void rejectsMissingIssuedAt() {

    String token = encode(validClaims().claims(claims -> claims.remove("iat")).build());

    assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
  }

  private JwtClaimsSet.Builder validClaims() {

    return JwtClaimsSet.builder()
        .issuer(ISSUER)
        .audience(List.of(AUDIENCE))
        .subject("1")
        .issuedAt(NOW)
        .expiresAt(NOW.plus(TTL))
        .id(UUID.randomUUID().toString())
        .claim("token_use", "access")
        .claim("scope", "ACCOUNT")
        .claim("sid", "550e8400-e29b-41d4-a716-446655440000");
  }

  private static JwsHeader accessTokenHeader() {

    return JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
  }

  private String encode(JwtClaimsSet claims) {

    return encoder.encode(JwtEncoderParameters.from(accessTokenHeader(), claims)).getTokenValue();
  }
}
