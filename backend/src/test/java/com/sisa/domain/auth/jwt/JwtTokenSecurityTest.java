package com.sisa.domain.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.MACSigner;
import com.sisa.domain.auth.config.JwtConfig;
import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtException;

@DisplayName("JWT Access Tokenセキュリティテスト")
class JwtTokenSecurityTest {

  private static final byte[] SECRET_BYTES =
      "0123456789abcdef".repeat(4).getBytes(StandardCharsets.UTF_8);

  private static final String SECRET = Base64.getEncoder().encodeToString(SECRET_BYTES);

  private static final String ISSUER = "tsunagu-work-test";

  private static final String AUDIENCE = "tsunagu-work-api-test";

  private static final Instant NOW = Instant.parse("2026-12-12T07:00:00Z");

  private static final Duration TTL = Duration.ofMinutes(15);

  private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private JwtProperties properties;

  private JwtEncoder encoder;

  private JwtTokenProvider provider;

  @BeforeEach
  void setUp() {

    JwtConfig config = new JwtConfig();

    properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, TTL, CLOCK_SKEW);

    SecretKey secretKey = config.jwtSecretKey(properties);

    encoder = config.jwtEncoder(secretKey);

    JwtDecoder decoder = config.jwtDecoder(secretKey, properties, CLOCK);

    provider = new JwtTokenProvider(encoder, decoder, properties, CLOCK);
  }

  @Test
  @DisplayName("正しい秘密鍵で署名されたJWTを許可する")
  void acceptsValidSignedToken() throws JOSEException {

    String token = sign(validClaims());

    VerifiedAccessToken verified = provider.verifyAccessToken(token);

    assertThat(verified.userId()).isEqualTo(1L);

    assertThat(verified.issuedAt()).isEqualTo(NOW);

    assertThat(verified.expiresAt()).isEqualTo(NOW.plus(TTL));
  }

  @Test
  @DisplayName("Payloadが改ざんされたJWTを拒否する")
  void rejectsTamperedPayload() throws JOSEException {

    String original =
        provider
            .issueAccessToken(
                1L,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    Map<String, Object> claims = validClaims();

    claims.put("sub", "999");

    String anotherToken = sign(claims);

    String[] originalParts = original.split("\\.", -1);

    String[] anotherParts = anotherToken.split("\\.", -1);

    String tampered = String.join(".", originalParts[0], anotherParts[1], originalParts[2]);

    assertThat(tampered).isNotEqualTo(original);

    assertInvalidToken(tampered);
  }

  @Test
  @DisplayName("署名のないJWTを拒否する")
  void rejectsUnsignedToken() throws JOSEException {

    String signedToken = sign(validClaims());

    String[] parts = signedToken.split("\\.", -1);

    String unsignedHeader = base64Url("{\"alg\":\"none\",\"typ\":\"JWT\"}");

    String unsignedToken = unsignedHeader + "." + parts[1] + ".";

    assertInvalidToken(unsignedToken);
  }

  @Test
  @DisplayName("署名部分が欠落したJWTを拒否する")
  void rejectsMissingSignature() throws JOSEException {

    String token = sign(validClaims());

    String[] parts = token.split("\\.", -1);

    assertInvalidToken(parts[0] + "." + parts[1] + ".");
  }

  @ParameterizedTest
  @ValueSource(strings = {"HS384", "HS512"})
  @DisplayName("HS256以外で署名されたJWTを拒否する")
  void rejectsUnsupportedAlgorithm(String algorithm) throws JOSEException {

    String token = sign(validClaims(), JWSAlgorithm.parse(algorithm), JOSEObjectType.JWT);

    assertInvalidToken(token);
  }

  @Test
  @DisplayName("Algorithm Headerが欠落したJWTを拒否する")
  void rejectsMissingAlgorithm() throws JOSEException {

    String token = sign(validClaims());

    String[] parts = token.split("\\.", -1);

    String invalidHeader = base64Url("{\"typ\":\"JWT\"}");

    String invalidToken = String.join(".", invalidHeader, parts[1], parts[2]);

    assertInvalidToken(invalidToken);
  }

  @Test
  @DisplayName("Token Typeが欠落したJWTを拒否する")
  void rejectsMissingType() throws JOSEException {

    String token = sign(validClaims(), JWSAlgorithm.HS256, null);

    assertInvalidToken(token);
  }

  @ParameterizedTest
  @ValueSource(strings = {"jwt", "at+jwt", "invalid"})
  @DisplayName("不正なToken TypeのJWTを拒否する")
  void rejectsInvalidType(String type) throws JOSEException {

    String token = sign(validClaims(), JWSAlgorithm.HS256, new JOSEObjectType(type));

    assertInvalidToken(token);
  }

  @ParameterizedTest
  @ValueSource(strings = {"iss", "aud", "sub", "jti", "iat", "exp", "token_use", "scope", "sid"})
  @DisplayName("必須Claimが欠落したJWTを拒否する")
  void rejectsMissingRequiredClaim(String claimName) throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.remove(claimName);

    assertInvalidToken(sign(claims));
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-1", "01", "+1", "1.0", "abc", "9223372036854775808"})
  @DisplayName("不正な会員IDを持つJWTを拒否する")
  void rejectsInvalidSubject(String subject) throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("sub", subject);

    assertInvalidToken(sign(claims));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "invalid-uuid", "1-1-1-1-1", "550E8400-E29B-41D4-A716-446655440000"})
  @DisplayName("不正なJWT IDを持つTokenを拒否する")
  void rejectsInvalidTokenId(String tokenId) throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("jti", tokenId);

    assertInvalidToken(sign(claims));
  }

  @Test
  @DisplayName("対象APIを含む複数のAudienceを許可する")
  void acceptsMultipleAudiences() throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("aud", List.of("another-api", AUDIENCE));

    VerifiedAccessToken verified = provider.verifyAccessToken(sign(claims));

    assertThat(verified.userId()).isEqualTo(1L);
  }

  @Test
  @DisplayName("不正なAudienceのJWTを拒否する")
  void rejectsInvalidAudience() throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("aud", List.of("another-api"));

    assertInvalidToken(sign(claims));
  }

  @Test
  @DisplayName("不正なIssuerのJWTを拒否する")
  void rejectsInvalidIssuer() throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("iss", "another-issuer");

    assertInvalidToken(sign(claims));
  }

  @Test
  @DisplayName("数値型のToken Useを持つJWTを拒否する")
  void rejectsNumericTokenUse() throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("token_use", 123);

    assertInvalidToken(sign(claims));
  }

  @Test
  @DisplayName("配列型のToken Useを持つJWTを拒否する")
  void rejectsArrayTokenUse() throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("token_use", List.of("access"));

    assertInvalidToken(sign(claims));
  }

  @ParameterizedTest
  @ValueSource(strings = {"iat", "exp"})
  @DisplayName("不正な日時型のClaimを拒否する")
  void rejectsInvalidTimestampType(String claimName) throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put(claimName, "invalid-timestamp");

    assertInvalidToken(sign(claims));
  }

  @ParameterizedTest
  @ValueSource(longs = {0, -1, -60})
  @DisplayName("有効期限が発行日時以前のJWTを拒否する")
  void rejectsInvalidTimestampOrder(long seconds) throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("exp", NOW.plusSeconds(seconds).getEpochSecond());

    assertInvalidToken(sign(claims));
  }

  @ParameterizedTest
  @CsvSource({"29, true", "30, false", "31, false"})
  @DisplayName("有効期限のClock Skew境界を検証する")
  void validatesExpirationBoundary(long expiredSeconds, boolean expectedValid)
      throws JOSEException {

    Instant expiresAt = NOW.minusSeconds(expiredSeconds);

    Instant issuedAt = expiresAt.minus(TTL);

    Map<String, Object> claims = claimsWithTimestamps(issuedAt, expiresAt);

    assertVerificationResult(sign(claims), expectedValid);
  }

  @ParameterizedTest
  @CsvSource({"29, true", "30, true", "31, false"})
  @DisplayName("未来の発行日時の境界を検証する")
  void validatesFutureIssuedAtBoundary(long futureSeconds, boolean expectedValid)
      throws JOSEException {

    Instant issuedAt = NOW.plusSeconds(futureSeconds);

    Instant expiresAt = issuedAt.plus(TTL);

    Map<String, Object> claims = claimsWithTimestamps(issuedAt, expiresAt);

    assertVerificationResult(sign(claims), expectedValid);
  }

  @ParameterizedTest
  @CsvSource({"1, true", "899, true", "900, true", "901, false"})
  @DisplayName("設定されたAccess Token有効期間の境界を検証する")
  void validatesTtlBoundary(long ttlSeconds, boolean expectedValid) throws JOSEException {

    Map<String, Object> claims = claimsWithTimestamps(NOW, NOW.plusSeconds(ttlSeconds));

    assertVerificationResult(sign(claims), expectedValid);
  }

  @Test
  @DisplayName("複数の会員のAccess Tokenを独立して検証する")
  void verifiesTokensForDifferentUsers() {

    IssuedAccessToken first =
        provider.issueAccessToken(
            1L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    IssuedAccessToken second =
        provider.issueAccessToken(
            2L,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")));

    VerifiedAccessToken firstVerified = provider.verifyAccessToken(first.tokenValue());

    VerifiedAccessToken secondVerified = provider.verifyAccessToken(second.tokenValue());

    assertThat(firstVerified.userId()).isEqualTo(1L);

    assertThat(secondVerified.userId()).isEqualTo(2L);

    assertThat(firstVerified.tokenId()).isNotEqualTo(secondVerified.tokenId());
  }

  @Test
  @DisplayName("JWT検証エラーのログにTokenと秘密鍵を出力しない")
  void doesNotExposeSensitiveValuesInLogs() {

    String token =
        provider
            .issueAccessToken(
                1L,
                new AccessTokenContext(
                    TenantContext.account(),
                    UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
            .tokenValue();

    JwtDecoder mockDecoder = mock(JwtDecoder.class);

    when(mockDecoder.decode(token))
        .thenThrow(new BadJwtException(token + " " + SECRET))
        .thenThrow(
            new JwtException(
                token + " " + SECRET, new IllegalStateException(token + " " + SECRET)));

    JwtTokenProvider mockProvider = new JwtTokenProvider(encoder, mockDecoder, properties, CLOCK);

    Logger logger = (Logger) LoggerFactory.getLogger(JwtTokenProvider.class);

    ListAppender<ILoggingEvent> appender = new ListAppender<>();

    appender.start();

    logger.addAppender(appender);

    try {

      assertThatThrownBy(() -> mockProvider.verifyAccessToken(token))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception ->
                  assertThat(exception.getErrorCode())
                      .isEqualTo(AuthErrorCode.ACCESS_TOKEN_INVALID));

      assertThat(appender.list).isEmpty();

      assertThatThrownBy(() -> mockProvider.verifyAccessToken(token))
          .isInstanceOfSatisfying(
              BusinessException.class,
              exception -> {
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.ACCESS_TOKEN_VALIDATION_FAILED);

                assertThat(exception.getMessage()).doesNotContain(token, SECRET);

                assertThat(exception.getCause()).isNull();
              });

      assertThat(appender.list)
          .singleElement()
          .satisfies(
              event -> {
                assertThat(event.getFormattedMessage())
                    .contains("JwtException")
                    .doesNotContain(token, SECRET);

                assertThat(event.getThrowableProxy()).isNull();
              });

    } finally {

      logger.detachAppender(appender);

      appender.stop();
    }
  }

  private static Map<String, Object> validClaims() {

    Map<String, Object> claims = new HashMap<>();

    claims.put("iss", ISSUER);
    claims.put("aud", List.of(AUDIENCE));
    claims.put("sub", "1");
    claims.put("jti", UUID.randomUUID().toString());
    claims.put("token_use", "access");
    claims.put("scope", "ACCOUNT");
    claims.put("sid", "550e8400-e29b-41d4-a716-446655440000");
    claims.put("iat", NOW.getEpochSecond());
    claims.put("exp", NOW.plus(TTL).getEpochSecond());

    return claims;
  }

  private static Map<String, Object> claimsWithTimestamps(Instant issuedAt, Instant expiresAt) {

    Map<String, Object> claims = validClaims();

    claims.put("iat", issuedAt.getEpochSecond());
    claims.put("exp", expiresAt.getEpochSecond());

    return claims;
  }

  private static String sign(Map<String, Object> claims) throws JOSEException {

    return sign(claims, JWSAlgorithm.HS256, JOSEObjectType.JWT);
  }

  private static String sign(
      Map<String, Object> claims, JWSAlgorithm algorithm, JOSEObjectType type)
      throws JOSEException {

    JWSHeader.Builder headerBuilder = new JWSHeader.Builder(algorithm);

    if (type != null) {

      headerBuilder.type(type);
    }

    JWSObject jws = new JWSObject(headerBuilder.build(), new Payload(claims));

    jws.sign(new MACSigner(SECRET_BYTES));

    return jws.serialize();
  }

  private static String base64Url(String value) {

    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(value.getBytes(StandardCharsets.UTF_8));
  }

  private void assertVerificationResult(String token, boolean expectedValid) {

    if (expectedValid) {

      VerifiedAccessToken verified = provider.verifyAccessToken(token);

      assertThat(verified.userId()).isEqualTo(1L);

    } else {

      assertInvalidToken(token);
    }
  }

  private void assertInvalidToken(String token) {

    assertThatThrownBy(() -> provider.verifyAccessToken(token))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.ACCESS_TOKEN_INVALID);

              assertThat(exception.getMessage()).doesNotContain(token);

              assertThat(exception.getCause()).isNull();
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"ACCOUNT", "TENANT"})
  @DisplayName("明示的なnull会社IDを持つ署名済みJWTを拒否する")
  void rejectsExplicitNullTenantId(String scope) throws JOSEException {

    Map<String, Object> claims = validClaims();

    claims.put("scope", scope);

    String payload = new Payload(claims).toString();

    assertThat(payload).endsWith("}");

    String rawPayload = payload.substring(0, payload.length() - 1) + ",\"tenant_id\":null}";

    JWSObject signed =
        new JWSObject(
            new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(),
            new Payload(rawPayload));

    signed.sign(new MACSigner(SECRET_BYTES));

    assertThat(signed.getPayload().toString()).contains("\"tenant_id\":null");

    assertInvalidToken(signed.serialize());
  }
}
