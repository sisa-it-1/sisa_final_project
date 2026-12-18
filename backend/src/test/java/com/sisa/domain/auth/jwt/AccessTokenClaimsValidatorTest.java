package com.sisa.domain.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.sisa.domain.auth.config.JwtProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

@DisplayName("Access Token Claim検証テスト")
class AccessTokenClaimsValidatorTest {

  private static final String SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

  private static final String ISSUER = "tsunagu-work-test";

  private static final String AUDIENCE = "tsunagu-work-api-test";

  private static final String TOKEN_ID = "550e8400-e29b-41d4-a716-446655440000";

  private static final Instant NOW = Instant.parse("2026-12-12T07:00:00Z");

  private static final Duration TTL = Duration.ofMinutes(15);

  private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

  private AccessTokenClaimsValidator validator;

  private Jwt jwt;

  @BeforeEach
  void setUp() {

    JwtProperties properties = new JwtProperties(SECRET, ISSUER, AUDIENCE, TTL, CLOCK_SKEW);

    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    validator = new AccessTokenClaimsValidator(properties, clock);

    jwt = mock(Jwt.class);

    when(jwt.getHeaders())
        .thenReturn(
            Map.of(
                "alg", "HS256",
                "typ", "JWT"));

    when(jwt.getClaims())
        .thenReturn(
            Map.of("iss", ISSUER, "token_use", "access", "scope", "ACCOUNT", "sid", TOKEN_ID));

    when(jwt.getAudience()).thenReturn(List.of(AUDIENCE));

    when(jwt.getSubject()).thenReturn("1");

    when(jwt.getId()).thenReturn(TOKEN_ID);

    when(jwt.getIssuedAt()).thenReturn(NOW);

    when(jwt.getExpiresAt()).thenReturn(NOW.plus(TTL));
  }

  @Test
  @DisplayName("正常なAccess TokenのClaimを許可する")
  void acceptsValidClaims() {

    assertValid();
  }

  @Test
  @DisplayName("Algorithmが存在しないJWTを拒否する")
  void rejectsMissingAlgorithm() {

    when(jwt.getHeaders()).thenReturn(Map.of("typ", "JWT"));

    assertInvalid();
  }

  @ParameterizedTest
  @ValueSource(strings = {"none", "HS384", "HS512", "RS256"})
  @DisplayName("HS256以外のAlgorithmを拒否する")
  void rejectsInvalidAlgorithm(String algorithm) {

    when(jwt.getHeaders()).thenReturn(Map.of("alg", algorithm, "typ", "JWT"));

    assertInvalid();
  }

  @Test
  @DisplayName("Token Typeが存在しないJWTを拒否する")
  void rejectsMissingType() {

    when(jwt.getHeaders()).thenReturn(Map.of("alg", "HS256"));

    assertInvalid();
  }

  @ParameterizedTest
  @ValueSource(strings = {"jwt", "at+jwt", "invalid", ""})
  @DisplayName("不正なToken Typeを拒否する")
  void rejectsInvalidType(String type) {

    when(jwt.getHeaders()).thenReturn(Map.of("alg", "HS256", "typ", type));

    assertInvalid();
  }

  @Test
  @DisplayName("Issuerが存在しないJWTを拒否する")
  void rejectsMissingIssuer() {

    when(jwt.getClaims()).thenReturn(Map.of("token_use", "access"));

    assertInvalid();
  }

  @Test
  @DisplayName("Issuerが一致しないJWTを拒否する")
  void rejectsInvalidIssuer() {

    when(jwt.getClaims())
        .thenReturn(
            Map.of(
                "iss", "another-issuer",
                "token_use", "access"));

    assertInvalid();
  }

  @Test
  @DisplayName("Audienceが存在しないJWTを拒否する")
  void rejectsMissingAudience() {

    when(jwt.getAudience()).thenReturn(null);

    assertInvalid();
  }

  @Test
  @DisplayName("空のAudienceを拒否する")
  void rejectsEmptyAudience() {

    when(jwt.getAudience()).thenReturn(List.of());

    assertInvalid();
  }

  @Test
  @DisplayName("対象APIを含まないAudienceを拒否する")
  void rejectsInvalidAudience() {

    when(jwt.getAudience()).thenReturn(List.of("another-api"));

    assertInvalid();
  }

  @Test
  @DisplayName("対象APIを含む複数のAudienceを許可する")
  void acceptsMultipleAudiences() {

    when(jwt.getAudience()).thenReturn(List.of("another-api", AUDIENCE));

    assertValid();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        " ",
        "0",
        "-1",
        "01",
        "+1",
        "1.0",
        "1e3",
        "abc",
        " 1",
        "1 ",
        "9223372036854775808",
        "10000000000000000000"
      })
  @DisplayName("不正な会員IDを拒否する")
  void rejectsInvalidSubject(String subject) {

    when(jwt.getSubject()).thenReturn(subject);

    assertInvalid();
  }

  @ParameterizedTest
  @ValueSource(strings = {"1", "100", "9223372036854775807"})
  @DisplayName("正のLong範囲内の会員IDを許可する")
  void acceptsValidSubject(String subject) {

    when(jwt.getSubject()).thenReturn(subject);

    assertValid();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "invalid-uuid", "1-1-1-1-1", "550E8400-E29B-41D4-A716-446655440000"})
  @DisplayName("正規形式ではないJWT IDを拒否する")
  void rejectsInvalidTokenId(String tokenId) {

    when(jwt.getId()).thenReturn(tokenId);

    assertInvalid();
  }

  @Test
  @DisplayName("Token Useが存在しないJWTを拒否する")
  void rejectsMissingTokenUse() {

    when(jwt.getClaims()).thenReturn(Map.of("iss", ISSUER));

    assertInvalid();
  }

  @ParameterizedTest
  @ValueSource(strings = {"refresh", "ACCESS", "unknown", ""})
  @DisplayName("Access Token以外の用途を拒否する")
  void rejectsInvalidTokenUse(String tokenUse) {

    when(jwt.getClaims())
        .thenReturn(
            Map.of(
                "iss", ISSUER,
                "token_use", tokenUse));

    assertInvalid();
  }

  @Test
  @DisplayName("文字列ではないToken Useを拒否する")
  void rejectsInvalidTokenUseType() {

    when(jwt.getClaims()).thenReturn(Map.of("iss", ISSUER, "token_use", 123));

    assertInvalid();
  }

  @Test
  @DisplayName("発行日時が存在しないJWTを拒否する")
  void rejectsMissingIssuedAt() {

    when(jwt.getIssuedAt()).thenReturn(null);

    assertInvalid();
  }

  @Test
  @DisplayName("有効期限が存在しないJWTを拒否する")
  void rejectsMissingExpiresAt() {

    when(jwt.getExpiresAt()).thenReturn(null);

    assertInvalid();
  }

  @ParameterizedTest
  @ValueSource(longs = {0, -1, -60})
  @DisplayName("有効期限が発行日時以前のJWTを拒否する")
  void rejectsInvalidTimestampOrder(long seconds) {

    when(jwt.getExpiresAt()).thenReturn(NOW.plusSeconds(seconds));

    assertInvalid();
  }

  @ParameterizedTest
  @CsvSource({"29, true", "30, false", "31, false"})
  @DisplayName("有効期限のClock Skew境界を検証する")
  void validatesExpirationBoundary(long expiredSeconds, boolean expectedValid) {

    Instant expiresAt = NOW.minusSeconds(expiredSeconds);

    when(jwt.getIssuedAt()).thenReturn(expiresAt.minus(TTL));

    when(jwt.getExpiresAt()).thenReturn(expiresAt);

    assertValidationResult(expectedValid);
  }

  @ParameterizedTest
  @CsvSource({"29, true", "30, true", "31, false"})
  @DisplayName("未来の発行日時のClock Skew境界を検証する")
  void validatesFutureIssuedAtBoundary(long futureSeconds, boolean expectedValid) {

    Instant issuedAt = NOW.plusSeconds(futureSeconds);

    when(jwt.getIssuedAt()).thenReturn(issuedAt);

    when(jwt.getExpiresAt()).thenReturn(issuedAt.plus(TTL));

    assertValidationResult(expectedValid);
  }

  @ParameterizedTest
  @CsvSource({"1, true", "899, true", "900, true", "901, false"})
  @DisplayName("Access Tokenの最大有効期間を検証する")
  void validatesTtlBoundary(long ttlSeconds, boolean expectedValid) {

    when(jwt.getExpiresAt()).thenReturn(NOW.plusSeconds(ttlSeconds));

    assertValidationResult(expectedValid);
  }

  private void assertValidationResult(boolean expectedValid) {

    if (expectedValid) {

      assertValid();

    } else {

      assertInvalid();
    }
  }

  private void assertValid() {

    OAuth2TokenValidatorResult result = validator.validate(jwt);

    assertThat(result.hasErrors()).isFalse();

    assertThat(result.getErrors()).isEmpty();
  }

  private void assertInvalid() {

    OAuth2TokenValidatorResult result = validator.validate(jwt);

    assertThat(result.hasErrors()).isTrue();

    assertThat(result.getErrors())
        .singleElement()
        .satisfies(
            error -> {
              assertThat(error.getErrorCode()).isEqualTo("invalid_token");

              assertThat(error.getDescription()).isEqualTo("Invalid access token.");
            });
  }

  @Test
  @DisplayName("TENANT Scopeの正常な認証コンテキストを許可する")
  void acceptsTenantContext() {

    when(jwt.getClaims())
        .thenReturn(
            Map.of(
                "iss",
                ISSUER,
                "token_use",
                "access",
                "scope",
                "TENANT",
                "tenant_id",
                Long.toString(Long.MAX_VALUE),
                "sid",
                TOKEN_ID));

    assertValid();
  }

  @Test
  @DisplayName("認証コンテキストがない旧JWTを拒否する")
  void rejectsMissingContext() {

    when(jwt.getClaims()).thenReturn(Map.of("iss", ISSUER, "token_use", "access"));

    assertInvalid();
  }
}
