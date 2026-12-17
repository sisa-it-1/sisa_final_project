package com.sisa.domain.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.config.JwtConfig;
import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

@DisplayName("署名済みJWTの認証コンテキスト連携テスト")
class AccessTokenContextSignedJwtTest {

  // テスト専用の固定鍵。実行環境の秘密鍵は使用しない。
  private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  private static final String ISSUER = "tsunagu-work-test";

  private static final String AUDIENCE = "tsunagu-work-api-test";

  private static final Instant NOW = Instant.parse("2026-12-16T07:00:00Z");

  private static final Duration TTL = Duration.ofMinutes(15);

  private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

  private static final UUID SESSION_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private JwtEncoder encoder;

  private JwtDecoder decoder;

  @BeforeEach
  void setUp() {

    JwtConfig config = new JwtConfig();

    JwtProperties properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, TTL, CLOCK_SKEW);

    SecretKey secretKey = config.jwtSecretKey(properties);

    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    encoder = config.jwtEncoder(secretKey);

    decoder = config.jwtDecoder(secretKey, properties, clock);
  }

  @Test
  @DisplayName("署名済みACCOUNT JWTから認証コンテキストを取得する")
  void restoresSignedAccountContext() {

    AccessTokenContext expected = new AccessTokenContext(TenantContext.account(), SESSION_ID);

    Jwt decoded = encodeAndDecode(expected.writeTo(validClaims()).build());

    assertThat(decoded.getSubject()).isEqualTo("42");

    assertThat(decoded.getClaims())
        .containsEntry("scope", "ACCOUNT")
        .containsEntry("sid", SESSION_ID.toString())
        .doesNotContainKey("tenant_id");

    assertThat(AccessTokenContext.fromClaims(decoded.getClaims())).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("署名済みTENANT JWTから会社IDとSession IDを取得する")
  void restoresSignedTenantContext(long tenantId) {

    AccessTokenContext expected =
        new AccessTokenContext(TenantContext.tenant(tenantId), SESSION_ID);

    Jwt decoded = encodeAndDecode(expected.writeTo(validClaims()).build());

    assertThat(decoded.getClaims())
        .containsEntry("scope", "TENANT")
        .containsEntry("tenant_id", Long.toString(tenantId))
        .containsEntry("sid", SESSION_ID.toString());

    AccessTokenContext restored = AccessTokenContext.fromClaims(decoded.getClaims());

    assertThat(restored).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "missing-scope",
        "missing-sid",
        "missing-tenant-id",
        "numeric-scope",
        "numeric-tenant-id",
        "invalid-sid",
        "account-tenant-id",
        "unknown-scope",
        "noncanonical-tenant-id",
        "overflow-tenant-id",
        "uppercase-sid",
        "array-sid"
      })
  @DisplayName("正しい署名でも不正な認証コンテキストを拒否する")
  void rejectsInvalidSignedContext(String scenario) {

    AccessTokenContext context = new AccessTokenContext(TenantContext.tenant(101L), SESSION_ID);

    JwtClaimsSet.Builder builder = context.writeTo(validClaims());

    builder.claims(
        claims -> {
          switch (scenario) {
            case "missing-scope" -> claims.remove("scope");

            case "missing-sid" -> claims.remove("sid");

            case "missing-tenant-id" -> claims.remove("tenant_id");

            case "numeric-scope" -> claims.put("scope", 1L);

            case "numeric-tenant-id" -> claims.put("tenant_id", 101L);

            case "invalid-sid" -> claims.put("sid", "invalid-uuid");

            case "account-tenant-id" -> claims.put("scope", "ACCOUNT");

            case "unknown-scope" -> claims.put("scope", "UNKNOWN");

            case "noncanonical-tenant-id" -> claims.put("tenant_id", "01");

            case "overflow-tenant-id" -> claims.put("tenant_id", "9223372036854775808");

            case "uppercase-sid" ->
                claims.put("sid", SESSION_ID.toString().toUpperCase(java.util.Locale.ROOT));

            case "array-sid" -> claims.put("sid", List.of(SESSION_ID.toString()));

            default -> throw new IllegalArgumentException("Unknown test scenario.");
          }
        });

    // 正しい署名であっても認証コンテキストが不正なら拒否する。
    assertThatThrownBy(() -> encodeAndDecode(builder.build())).isInstanceOf(BadJwtException.class);
  }

  private static JwtClaimsSet.Builder validClaims() {

    return JwtClaimsSet.builder()
        .issuer(ISSUER)
        .audience(List.of(AUDIENCE))
        .subject("42")
        .issuedAt(NOW)
        .expiresAt(NOW.plus(TTL))
        .id(UUID.randomUUID().toString())
        .claim("token_use", "access");
  }

  private Jwt encodeAndDecode(JwtClaimsSet claims) {

    JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();

    String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();

    return decoder.decode(token);
  }
}
