package com.sisa.domain.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sisa.domain.auth.config.JwtConfig;
import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncodingException;

@DisplayName("JWT Access Token発行テスト")
class JwtTokenProviderTest {

  private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  private static final String ISSUER = "tsunagu-work-test";

  private static final String AUDIENCE = "tsunagu-work-api-test";

  private static final Instant NOW = Instant.parse("2026-12-12T07:00:00Z");

  private static final Duration TTL = Duration.ofMinutes(15);

  private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private JwtConfig config;

  private JwtProperties properties;

  private SecretKey secretKey;

  private JwtEncoder encoder;

  private JwtDecoder decoder;

  private JwtTokenProvider provider;

  @BeforeEach
  void setUp() {

    config = new JwtConfig();

    properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, TTL, CLOCK_SKEW);

    secretKey = config.jwtSecretKey(properties);

    encoder = config.jwtEncoder(secretKey);

    decoder = config.jwtDecoder(secretKey, properties, CLOCK);

    provider = new JwtTokenProvider(encoder, decoder, properties, CLOCK);
  }

  @Test
  @DisplayName("正常なAccess Tokenを発行する")
  void issuesValidAccessToken() {

    IssuedAccessToken result =
        provider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    assertThat(result.tokenValue()).isNotBlank();

    assertThat(result.tokenValue().split("\\.")).hasSize(3);

    assertThat(result.issuedAt()).isEqualTo(NOW);

    assertThat(result.expiresAt()).isEqualTo(NOW.plus(TTL));

    assertThat(result.expiresInSeconds()).isEqualTo(900);

    Jwt decoded = decoder.decode(result.tokenValue());

    assertThat(decoded.getSubject()).isEqualTo("1");

    assertThat(decoded.getClaimAsString("iss")).isEqualTo(ISSUER);

    assertThat(decoded.getAudience()).containsExactly(AUDIENCE);

    assertThat(decoded.getIssuedAt()).isEqualTo(result.issuedAt());

    assertThat(decoded.getExpiresAt()).isEqualTo(result.expiresAt());

    assertThat(decoded.getClaimAsString("token_use")).isEqualTo("access");

    assertThat(decoded.getHeaders()).containsEntry("alg", "HS256").containsEntry("typ", "JWT");

    assertThat(decoded.getId()).isEqualTo(UUID.fromString(decoded.getId()).toString());

    assertThat(decoded.getClaims())
        .containsOnlyKeys("sub", "iss", "aud", "iat", "exp", "jti", "token_use", "scope", "sid")
        .containsEntry("scope", "ACCOUNT")
        .containsEntry("sid", "550e8400-e29b-41d4-a716-446655440000");
  }

  @Test
  @DisplayName("発行日時を秒単位に正規化する")
  void truncatesIssuedAtToSeconds() {

    Clock fractionalClock = Clock.fixed(NOW.plusNanos(583_000_000), ZoneOffset.UTC);

    JwtTokenProvider fractionalProvider =
        new JwtTokenProvider(encoder, decoder, properties, fractionalClock);

    IssuedAccessToken result =
        fractionalProvider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    assertThat(result.issuedAt()).isEqualTo(NOW);

    assertThat(result.expiresAt()).isEqualTo(NOW.plus(TTL));

    Jwt decoded = decoder.decode(result.tokenValue());

    assertThat(decoded.getIssuedAt()).isEqualTo(result.issuedAt());

    assertThat(decoded.getExpiresAt()).isEqualTo(result.expiresAt());
  }

  @Test
  @DisplayName("設定されたAccess Token有効期限を使用する")
  void usesConfiguredAccessTokenTtl() {

    Duration customTtl = Duration.ofMinutes(5);

    JwtProperties customProperties =
        new JwtProperties(SECRET, ISSUER, AUDIENCE, customTtl, CLOCK_SKEW);

    JwtDecoder customDecoder = config.jwtDecoder(secretKey, customProperties, CLOCK);

    JwtTokenProvider customProvider =
        new JwtTokenProvider(encoder, customDecoder, customProperties, CLOCK);

    IssuedAccessToken result =
        customProvider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    assertThat(result.expiresAt()).isEqualTo(NOW.plus(customTtl));

    assertThat(result.expiresInSeconds()).isEqualTo(300);

    Jwt decoded = customDecoder.decode(result.tokenValue());

    assertThat(decoded.getExpiresAt()).isEqualTo(result.expiresAt());
  }

  @Test
  @DisplayName("最大のLong値を会員IDとして使用できる")
  void acceptsMaximumUserId() {

    IssuedAccessToken result =
        provider.issueAccessToken(
            Long.MAX_VALUE,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    Jwt decoded = decoder.decode(result.tokenValue());

    assertThat(decoded.getSubject()).isEqualTo(Long.toString(Long.MAX_VALUE));
  }

  @Test
  @DisplayName("同一会員への同時刻の発行でも異なるJWT IDを生成する")
  void generatesUniqueTokenIds() {

    IssuedAccessToken first =
        provider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    IssuedAccessToken second =
        provider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    Jwt firstJwt = decoder.decode(first.tokenValue());

    Jwt secondJwt = decoder.decode(second.tokenValue());

    assertThat(firstJwt.getSubject()).isEqualTo(secondJwt.getSubject());

    assertThat(firstJwt.getIssuedAt()).isEqualTo(secondJwt.getIssuedAt());

    assertThat(firstJwt.getExpiresAt()).isEqualTo(secondJwt.getExpiresAt());

    assertThat(firstJwt.getId()).isNotEqualTo(secondJwt.getId());

    assertThat(first.tokenValue()).isNotEqualTo(second.tokenValue());
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(longs = {0, -1, Long.MIN_VALUE})
  @DisplayName("不正な会員IDではJWTを発行しない")
  void rejectsInvalidUserId(Long userId) {

    JwtEncoder mockEncoder = mock(JwtEncoder.class);

    JwtTokenProvider mockProvider = new JwtTokenProvider(mockEncoder, decoder, properties, CLOCK);

    assertThatThrownBy(
            () ->
                mockProvider.issueAccessToken(
                    userId,
                    new AccessTokenContext(
                        TenantContext.account(),
                        UUID.fromString("550e8400-e29b-41d4-a716-446655440000"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("User ID must be a positive integer.");

    verifyNoInteractions(mockEncoder);
  }

  @Test
  @DisplayName("JWT署名処理の失敗を正常結果に変換しない")
  void propagatesJwtEncodingFailure() {

    JwtEncoder mockEncoder = mock(JwtEncoder.class);

    JwtEncodingException failure = new JwtEncodingException("JWT encoding failed.");

    when(mockEncoder.encode(any())).thenThrow(failure);

    JwtTokenProvider mockProvider = new JwtTokenProvider(mockEncoder, decoder, properties, CLOCK);

    assertThatThrownBy(
            () ->
                mockProvider.issueAccessToken(
                    1L,
                    new AccessTokenContext(
                        TenantContext.account(),
                        UUID.fromString("550e8400-e29b-41d4-a716-446655440000"))))
        .isSameAs(failure);

    verify(mockEncoder).encode(any());

    verifyNoMoreInteractions(mockEncoder);
  }

  @Test
  @DisplayName("発行結果の文字列表現にJWTを出力しない")
  void hidesTokenValueInToString() {

    IssuedAccessToken result =
        provider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    assertThat(result.toString())
        .contains("tokenValue=REDACTED")
        .contains(result.issuedAt().toString())
        .contains(result.expiresAt().toString())
        .doesNotContain(result.tokenValue());
  }

  @Test
  @DisplayName("認証コンテキストなしではJWTを発行しない")
  void rejectsMissingAccessTokenContext() {

    JwtEncoder mockEncoder = mock(JwtEncoder.class);

    JwtTokenProvider mockProvider = new JwtTokenProvider(mockEncoder, decoder, properties, CLOCK);

    assertThatThrownBy(() -> mockProvider.issueAccessToken(1L, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Access token context must not be null.");

    verifyNoInteractions(mockEncoder);
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("TENANT ScopeとSession IDを署名済みJWTに含める")
  void issuesTenantAccessToken(long tenantId) {

    UUID familyId = UUID.randomUUID();

    AccessTokenContext expected = new AccessTokenContext(TenantContext.tenant(tenantId), familyId);

    IssuedAccessToken issued = provider.issueAccessToken(1L, expected);

    Jwt decoded = decoder.decode(issued.tokenValue());

    assertThat(decoded.getClaims())
        .containsEntry("scope", "TENANT")
        .containsEntry("tenant_id", Long.toString(tenantId))
        .containsEntry("sid", familyId.toString());

    assertThat(AccessTokenContext.fromClaims(decoded.getClaims())).isEqualTo(expected);
  }
}
