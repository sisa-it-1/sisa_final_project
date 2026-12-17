package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleIdTokenVerifier;
import com.sisa.domain.auth.google.GoogleIdentity;
import com.sisa.global.error.BusinessException;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

@DisplayName("Google ID Token署名・Claim検証テスト")
class GoogleIdTokenVerifierTest {
  private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
  private static final Instant NOW = Instant.parse("2026-12-15T07:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final String CLIENT = "123-example.apps.googleusercontent.com";
  private static final String NONCE = "A".repeat(43);
  private static final Duration TIMEOUT = Duration.ofSeconds(3);
  private static final GoogleAuthProperties PROPERTIES =
      new GoogleAuthProperties(true, CLIENT, TIMEOUT, TIMEOUT);
  private static RSAKey key;
  private static RSAKey otherKey;
  private MockRestServiceServer server;
  private GoogleIdTokenVerifier verifier;

  @BeforeAll
  static void generateKeys() throws Exception {
    key = new RSAKeyGenerator(2048).keyID("google-test").generate();
    otherKey = new RSAKeyGenerator(2048).keyID("google-test").generate();
  }

  @AfterAll
  static void closeFactory() {
    FACTORY.close();
  }

  @BeforeEach
  void setUp() {
    RestTemplate rest = new RestTemplate();
    server = MockRestServiceServer.bindTo(rest).build();
    verifier =
        new GoogleIdTokenVerifier(
            PROPERTIES, GoogleAuthConfig.createDecoder(rest, CLOCK), FACTORY.getValidator(), CLOCK);
  }

  private void expectKeys() {
    server
        .expect(requestTo(GoogleAuthConfig.GOOGLE_JWK_SET_URI))
        .andRespond(
            withSuccess(new JWKSet(key.toPublicJWK()).toString(), MediaType.APPLICATION_JSON));
  }

  private String signed(Consumer<JWTClaimsSet.Builder> customizer, RSAKey signingKey)
      throws Exception {
    JWTClaimsSet.Builder claims =
        new JWTClaimsSet.Builder()
            .issuer("https://accounts.google.com")
            .audience(CLIENT)
            .subject("google-subject-1")
            .issueTime(Date.from(NOW.minusSeconds(30)))
            .expirationTime(Date.from(NOW.plusSeconds(600)))
            .claim("email", "User@gmail.com")
            .claim("email_verified", true)
            .claim("name", " Google User ")
            .claim("nonce", NONCE);
    customizer.accept(claims);
    return signClaims(claims.build(), signingKey, JWSAlgorithm.RS256);
  }

  private String signClaims(JWTClaimsSet claims, RSAKey signingKey, JWSAlgorithm algorithm)
      throws Exception {
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(algorithm).keyID(signingKey.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(signingKey));
    return jwt.serialize();
  }

  private void rejects(String token, AuthErrorCode expected) {
    assertThatThrownBy(() -> verifier.verify(token))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> {
              assertThat(error.getErrorCode()).isEqualTo(expected);
              assertThat(error.getCause()).isNull();
            });
  }

  @Test
  @DisplayName("正常な署名を検証し正規化した会員情報を返す")
  void valid() throws Exception {
    expectKeys();
    GoogleIdentity result = verifier.verify(signed(b -> {}, key));
    assertThat(result.subject()).isEqualTo("google-subject-1");
    assertThat(result.email()).isEqualTo("user@gmail.com");
    assertThat(result.displayName()).isEqualTo("Google User");
    assertThat(result.nonce()).isEqualTo(NONCE);
    assertThat(result.toString()).isEqualTo("GoogleIdentity[REDACTED]");
    // 同一公開鍵を再利用する。Nonceの再利用拒否はCommit 2の責務。
    assertThat(verifier.verify(signed(b -> {}, key))).isEqualTo(result);
    server.verify();
  }

  @Test
  @DisplayName("許可された短いIssuerも検証する")
  void shortIssuer() throws Exception {
    expectKeys();
    assertThat(verifier.verify(signed(b -> b.issuer("accounts.google.com"), key)).subject())
        .isEqualTo("google-subject-1");
    server.verify();
  }

  @Test
  @DisplayName("検証済みWorkspaceメールを許可する")
  void workspace() throws Exception {
    expectKeys();
    assertThat(
            verifier
                .verify(
                    signed(
                        b -> b.claim("email", "user@example.com").claim("hd", "example.com"), key))
                .email())
        .isEqualTo("user@example.com");
    server.verify();
  }

  @Test
  @DisplayName("異なるRSA鍵で署名されたTokenを拒否する")
  void wrongSignature() throws Exception {
    expectKeys();
    rejects(signed(b -> {}, otherKey), AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
    server.verify();
  }

  @Test
  @DisplayName("RS256以外で署名されたTokenを拒否する")
  void wrongAlgorithm() throws Exception {
    JWTClaimsSet claims = SignedJWT.parse(signed(b -> {}, key)).getJWTClaimsSet();
    rejects(signClaims(claims, key, JWSAlgorithm.RS384), AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
    server.verify();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "issuer",
        "audience",
        "multi-audience",
        "azp",
        "expired",
        "future",
        "missing-iat",
        "missing-exp",
        "subject",
        "email",
        "email-verified",
        "email-string",
        "external-email",
        "invalid-hd",
        "nonce",
        "missing-nonce",
        "future-nbf"
      })
  @DisplayName("不正なClaimを持つ署名済みTokenを拒否する")
  void invalidClaim(String scenario) throws Exception {
    expectKeys();
    String token =
        signed(
            b -> {
              switch (scenario) {
                case "issuer" -> b.issuer("https://evil.example");
                case "audience" -> b.audience("other-client");
                case "multi-audience" -> b.audience(List.of(CLIENT, "other-client"));
                case "azp" -> b.claim("azp", "other-client");
                case "expired" -> b.expirationTime(Date.from(NOW));
                case "future" -> b.issueTime(Date.from(NOW.plusSeconds(31)));
                case "missing-iat" -> b.issueTime(null);
                case "missing-exp" -> b.expirationTime(null);
                case "subject" -> b.subject("");
                case "email" -> b.claim("email", "not-an-email@gmail.com ");
                case "email-verified" -> b.claim("email_verified", false);
                case "email-string" -> b.claim("email_verified", "true");
                case "external-email" -> b.claim("email", "user@example.com");
                case "invalid-hd" -> b.claim("email", "user@example.com").claim("hd", " ");
                case "nonce" -> b.claim("nonce", "invalid");
                case "missing-nonce" -> b.claim("nonce", null);
                case "future-nbf" -> b.notBeforeTime(Date.from(NOW.plusSeconds(31)));
                default -> throw new AssertionError(scenario);
              }
            },
            key);
    rejects(token, AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
    server.verify();
  }

  @Test
  @DisplayName("不正な表示名には既定値を使用する")
  void fallbackName() throws Exception {
    expectKeys();
    assertThat(verifier.verify(signed(b -> b.claim("name", "a".repeat(101)), key)).displayName())
        .isEqualTo("Google User");
    server.verify();
  }

  @Test
  @DisplayName("Google公開鍵取得障害を不正Tokenと区別する")
  void keyFailure() throws Exception {
    server.expect(requestTo(GoogleAuthConfig.GOOGLE_JWK_SET_URI)).andRespond(withServerError());
    rejects(signed(b -> {}, key), AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE);
    server.verify();
  }

  @Test
  @DisplayName("公開鍵取得のTimeoutは503として扱う")
  void keyTimeout() throws Exception {
    server
        .expect(requestTo(GoogleAuthConfig.GOOGLE_JWK_SET_URI))
        .andRespond(
            request -> {
              throw new java.net.SocketTimeoutException("Simulated timeout");
            });
    rejects(signed(b -> {}, key), AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE);
    server.verify();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "a.b", "a.b.", "a.b.c.d", " a.b.c", "a.b.c="})
  @DisplayName("不正な形式をDecoderに渡さない")
  void invalidFormat(String value) {
    JwtDecoder decoder = mock(JwtDecoder.class);
    verifier = new GoogleIdTokenVerifier(PROPERTIES, decoder, FACTORY.getValidator(), CLOCK);
    rejects(value, AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
    verifyNoInteractions(decoder);
  }

  @Test
  @DisplayName("過大なTokenをDecoderに渡さない")
  void tooLong() {
    JwtDecoder decoder = mock(JwtDecoder.class);
    verifier = new GoogleIdTokenVerifier(PROPERTIES, decoder, FACTORY.getValidator(), CLOCK);
    rejects("a".repeat(8192) + ".b.c", AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
    verifyNoInteractions(decoder);
  }

  @Test
  @DisplayName("無効設定では外部通信せず認証を拒否する")
  void disabled() {
    verifier =
        new GoogleAuthConfig()
            .googleIdTokenVerifier(
                new GoogleAuthProperties(false, "", TIMEOUT, TIMEOUT),
                FACTORY.getValidator(),
                CLOCK);
    rejects("a.b.c", AuthErrorCode.GOOGLE_AUTH_DISABLED);
  }

  @Test
  @DisplayName("予期しないDecoder障害を内部エラーとする")
  void unexpected() {
    JwtDecoder decoder = mock(JwtDecoder.class);
    when(decoder.decode("a.b.c")).thenThrow(new JwtException("internal detail"));
    verifier = new GoogleIdTokenVerifier(PROPERTIES, decoder, FACTORY.getValidator(), CLOCK);
    rejects("a.b.c", AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED);
  }

  @ParameterizedTest
  @ValueSource(strings = {"issuer", "subject"})
  @DisplayName("必須のIssuerまたはSubjectが欠落した署名済みTokenを拒否する")
  void missingRequiredIdentityClaim(String claim) throws Exception {
    expectKeys();
    rejects(
        signed(
            b -> {
              if ("issuer".equals(claim)) {
                b.issuer(null);
              } else {
                b.subject(null);
              }
            },
            key),
        AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
    server.verify();
  }

  @Test
  @DisplayName("正しいAuthorized Partyを持つ署名済みTokenを許可する")
  void matchingAuthorizedParty() throws Exception {
    expectKeys();
    assertThat(verifier.verify(signed(b -> b.claim("azp", CLIENT), key)).subject())
        .isEqualTo("google-subject-1");
    server.verify();
  }

  @Test
  @DisplayName("発行時刻と利用開始時刻の許容境界を持つ署名済みTokenを許可する")
  void signedTimeBoundary() throws Exception {
    expectKeys();
    assertThat(
            verifier
                .verify(
                    signed(
                        b ->
                            b.issueTime(Date.from(NOW.plusSeconds(30)))
                                .notBeforeTime(Date.from(NOW.plusSeconds(30))),
                        key))
                .subject())
        .isEqualTo("google-subject-1");
    server.verify();
  }
}
