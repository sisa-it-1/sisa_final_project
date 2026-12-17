package com.sisa.domain.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.sisa.domain.auth.config.JwtConfig;
import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;

@DisplayName("JWT Access Token検証テスト")
class JwtTokenProviderValidationTest {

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

  private JwtTokenProvider provider;

  @BeforeEach
  void setUp() {

    config = new JwtConfig();

    properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, TTL, CLOCK_SKEW);

    SecretKey secretKey = config.jwtSecretKey(properties);

    encoder = config.jwtEncoder(secretKey);

    decoder = config.jwtDecoder(secretKey, properties, CLOCK);

    provider = new JwtTokenProvider(encoder, decoder, properties, CLOCK);
  }

  @Test
  @DisplayName("正常なAccess Tokenから検証済み情報を取得する")
  void verifiesValidAccessToken() {

    IssuedAccessToken issued =
        provider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    VerifiedAccessToken verified = provider.verifyAccessToken(issued.tokenValue());

    assertThat(verified.userId()).isEqualTo(1L);

    assertThat(verified.issuedAt()).isEqualTo(issued.issuedAt());

    assertThat(verified.expiresAt()).isEqualTo(issued.expiresAt());

    assertThat(verified.tokenId()).isEqualTo(decoder.decode(issued.tokenValue()).getId());

    assertThat(verified.tokenId()).isEqualTo(UUID.fromString(verified.tokenId()).toString());

    assertThat(verified.context())
        .isEqualTo(
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    assertThat(verified.toString())
        .isEqualTo("VerifiedAccessToken[REDACTED]")
        .doesNotContain(issued.tokenValue());
  }

  @Test
  @DisplayName("最大のLong値を会員IDとして取得できる")
  void verifiesMaximumUserId() {

    IssuedAccessToken issued =
        provider.issueAccessToken(
            Long.MAX_VALUE,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    VerifiedAccessToken verified = provider.verifyAccessToken(issued.tokenValue());

    assertThat(verified.userId()).isEqualTo(Long.MAX_VALUE);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "\t\n"})
  @DisplayName("空のAccess TokenをDecoderに渡さず拒否する")
  void rejectsBlankToken(String tokenValue) {

    JwtDecoder mockDecoder = mock(JwtDecoder.class);

    JwtTokenProvider mockProvider = new JwtTokenProvider(encoder, mockDecoder, properties, CLOCK);

    assertTokenFailure(mockProvider, tokenValue, AuthErrorCode.ACCESS_TOKEN_INVALID);

    verifyNoInteractions(mockDecoder);
  }

  @Test
  @DisplayName("不正なJWT形式を拒否する")
  void rejectsMalformedToken() {

    assertTokenFailure(provider, "invalid-jwt-token", AuthErrorCode.ACCESS_TOKEN_INVALID);
  }

  @Test
  @DisplayName("異なる秘密鍵で署名されたAccess Tokenを拒否する")
  void rejectsTokenSignedWithDifferentKey() {

    String otherSecret = Base64.getEncoder().encodeToString(new byte[32]);

    JwtProperties otherProperties =
        new JwtProperties(otherSecret, ISSUER, AUDIENCE, TTL, CLOCK_SKEW);

    JwtEncoder otherEncoder = config.jwtEncoder(config.jwtSecretKey(otherProperties));

    JwtTokenProvider otherProvider =
        new JwtTokenProvider(otherEncoder, decoder, otherProperties, CLOCK);

    String tokenValue =
        otherProvider
            .issueAccessToken(
                1L,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    assertTokenFailure(provider, tokenValue, AuthErrorCode.ACCESS_TOKEN_INVALID);
  }

  @Test
  @DisplayName("署名が改ざんされたAccess Tokenを拒否する")
  void rejectsTamperedSignature() {

    String tokenValue =
        provider
            .issueAccessToken(
                1L,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    String[] parts = tokenValue.split("\\.", -1);

    assertThat(parts).hasSize(3);

    String signature = parts[2];

    char replacement = signature.charAt(0) == 'A' ? 'B' : 'A';

    parts[2] = replacement + signature.substring(1);

    String tamperedToken = String.join(".", parts);

    assertThat(tamperedToken).isNotEqualTo(tokenValue);

    assertTokenFailure(provider, tamperedToken, AuthErrorCode.ACCESS_TOKEN_INVALID);
  }

  @Test
  @DisplayName("Clock Skewを超えて期限切れとなったAccess Tokenを拒否する")
  void rejectsExpiredToken() {

    Instant oldIssuedAt = NOW.minus(TTL).minus(CLOCK_SKEW).minusSeconds(1);

    Clock oldClock = Clock.fixed(oldIssuedAt, ZoneOffset.UTC);

    JwtTokenProvider oldProvider = new JwtTokenProvider(encoder, decoder, properties, oldClock);

    String tokenValue =
        oldProvider
            .issueAccessToken(
                1L,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    assertTokenFailure(provider, tokenValue, AuthErrorCode.ACCESS_TOKEN_INVALID);
  }

  @Test
  @DisplayName("必須の発行日時が存在しないJWTを拒否する")
  void rejectsMissingIssuedAt() {

    String tokenValue = encode(validClaims().claims(claims -> claims.remove("iat")).build());

    assertTokenFailure(provider, tokenValue, AuthErrorCode.ACCESS_TOKEN_INVALID);
  }

  @Test
  @DisplayName("Access Token以外の用途を持つJWTを拒否する")
  void rejectsInvalidTokenUse() {

    String tokenValue = encode(validClaims().claim("token_use", "refresh").build());

    assertTokenFailure(provider, tokenValue, AuthErrorCode.ACCESS_TOKEN_INVALID);
  }

  @Test
  @DisplayName("不正なJWTの例外にToken原文を含めない")
  void hidesTokenFromInvalidTokenException() {

    String tokenValue =
        provider
            .issueAccessToken(
                1L,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    JwtDecoder mockDecoder = mock(JwtDecoder.class);

    when(mockDecoder.decode(tokenValue))
        .thenThrow(new BadJwtException("Invalid token: " + tokenValue));

    JwtTokenProvider mockProvider = new JwtTokenProvider(encoder, mockDecoder, properties, CLOCK);

    assertTokenFailure(mockProvider, tokenValue, AuthErrorCode.ACCESS_TOKEN_INVALID);

    verify(mockDecoder).decode(tokenValue);

    verifyNoMoreInteractions(mockDecoder);
  }

  @Test
  @DisplayName("JWT検証基盤の障害を認証失敗と区別する")
  void handlesJwtDecoderFailure() {

    String tokenValue =
        provider
            .issueAccessToken(
                1L,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    JwtDecoder mockDecoder = mock(JwtDecoder.class);

    when(mockDecoder.decode(tokenValue))
        .thenThrow(
            new JwtException(
                "Decoder failure: " + tokenValue, new IllegalStateException(tokenValue)));

    JwtTokenProvider mockProvider = new JwtTokenProvider(encoder, mockDecoder, properties, CLOCK);

    assertTokenFailure(mockProvider, tokenValue, AuthErrorCode.ACCESS_TOKEN_VALIDATION_FAILED);

    verify(mockDecoder).decode(tokenValue);

    verifyNoMoreInteractions(mockDecoder);
  }

  @Test
  @DisplayName("予期しない内部例外を認証失敗に変換しない")
  void handlesUnexpectedRuntimeException() {

    String tokenValue =
        provider
            .issueAccessToken(
                1L,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    JwtDecoder mockDecoder = mock(JwtDecoder.class);

    when(mockDecoder.decode(tokenValue))
        .thenThrow(new IllegalStateException("Unexpected failure: " + tokenValue));

    JwtTokenProvider mockProvider = new JwtTokenProvider(encoder, mockDecoder, properties, CLOCK);

    assertTokenFailure(mockProvider, tokenValue, AuthErrorCode.ACCESS_TOKEN_VALIDATION_FAILED);

    verify(mockDecoder).decode(tokenValue);

    verifyNoMoreInteractions(mockDecoder);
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

  private String encode(JwtClaimsSet claims) {

    JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();

    return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
  }

  private static void assertTokenFailure(
      JwtTokenProvider provider, String tokenValue, AuthErrorCode expectedErrorCode) {

    assertThatThrownBy(() -> provider.verifyAccessToken(tokenValue))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

              assertThat(exception.getMessage()).isEqualTo(expectedErrorCode.getMessage());

              assertThat(exception.getCause()).isNull();

              if (tokenValue != null && !tokenValue.isBlank()) {

                assertThat(exception.getMessage()).doesNotContain(tokenValue);

                assertThat(exception.toString()).doesNotContain(tokenValue);
              }
            });
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("署名済みTENANT JWTの認証コンテキストを保持する")
  void verifiesTenantContext(long tenantId) {

    UUID familyId = UUID.randomUUID();

    AccessTokenContext expected = new AccessTokenContext(TenantContext.tenant(tenantId), familyId);

    IssuedAccessToken issued = provider.issueAccessToken(1L, expected);

    VerifiedAccessToken verified = provider.verifyAccessToken(issued.tokenValue());

    assertThat(verified.context()).isEqualTo(expected);

    assertThat(verified.context().sessionId()).isEqualTo(familyId);

    assertThat(verified.context().tenantContext().tenantId()).isEqualTo(tenantId);

    assertThat(verified.toString())
        .isEqualTo("VerifiedAccessToken[REDACTED]")
        .doesNotContain(issued.tokenValue(), familyId.toString());
  }

  @Test
  @DisplayName("検証結果に認証コンテキストがない場合は拒否する")
  void rejectsMissingVerifiedContext() {

    assertThatThrownBy(
            () ->
                new VerifiedAccessToken(1L, UUID.randomUUID().toString(), NOW, NOW.plus(TTL), null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("Access token context must not be null.");
  }
}
