package com.sisa.domain.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleIdTokenVerifier;
import com.sisa.global.error.BusinessException;
import com.sun.net.httpserver.HttpServer;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

@DisplayName("Google認証設定・防御的Claim検証の補完テスト")
class GoogleAuthCoverageTest {
  private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
  private static final Instant NOW = Instant.parse("2026-12-15T07:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final String CLIENT = "123-example.apps.googleusercontent.com";
  private static final String NONCE = "A".repeat(43);
  private static final Duration TIMEOUT = Duration.ofSeconds(3);
  private static final GoogleAuthProperties PROPERTIES =
      new GoogleAuthProperties(true, CLIENT, TIMEOUT, TIMEOUT);
  private JwtDecoder decoder;
  private Jwt jwt;
  private Map<String, Object> claims;
  private GoogleIdTokenVerifier verifier;

  @AfterAll
  static void closeFactory() {
    FACTORY.close();
  }

  @BeforeEach
  void setUp() {
    decoder = mock(JwtDecoder.class);
    jwt = mock(Jwt.class);
    claims = new HashMap<>();
    claims.put("iss", "https://accounts.google.com");
    claims.put("sub", "google-subject-1");
    claims.put("email", "user@gmail.com");
    claims.put("email_verified", true);
    claims.put("nonce", NONCE);
    claims.put("name", "Google User");
    when(jwt.getClaims()).thenReturn(claims);
    when(jwt.getHeaders()).thenReturn(Map.of("alg", "RS256"));
    when(jwt.getAudience()).thenReturn(List.of(CLIENT));
    when(jwt.getIssuedAt()).thenReturn(NOW.minusSeconds(30));
    when(jwt.getExpiresAt()).thenReturn(NOW.plusSeconds(600));
    when(decoder.decode("a.b.c")).thenReturn(jwt);
    verifier = new GoogleIdTokenVerifier(PROPERTIES, decoder, FACTORY.getValidator(), CLOCK);
  }

  private void rejects(AuthErrorCode expected) {
    assertThatThrownBy(() -> verifier.verify("a.b.c"))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> {
              assertThat(error.getErrorCode()).isEqualTo(expected);
              assertThat(error.getCause()).isNull();
            });
  }

  @Test
  @DisplayName("有効設定でGoogle専用Verifierを生成する")
  void enabledConfiguration() {
    GoogleIdTokenVerifier enabled =
        new GoogleAuthConfig().googleIdTokenVerifier(PROPERTIES, FACTORY.getValidator(), CLOCK);
    assertThat(enabled).isNotNull();
    // 不正形式を使用し、実Googleへの通信は行わない。
    assertThatThrownBy(() -> enabled.verify("invalid"))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(AuthErrorCode.GOOGLE_ID_TOKEN_INVALID));
  }

  @Test
  @DisplayName("公開鍵取得用HTTPクライアントはRedirectを追跡しない")
  void redirectIsNotFollowed() throws Exception {
    // 外部通信ではなく、Loopback上の一時HTTPサーバーで実際のFactoryを検証する。
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    AtomicInteger targetHits = new AtomicInteger();
    try {
      server.createContext(
          "/keys",
          exchange -> {
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
          });
      server.createContext(
          "/target",
          exchange -> {
            targetHits.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
          });
      server.start();
      RestTemplate rest = new RestTemplate(GoogleAuthConfig.createRequestFactory(PROPERTIES));
      ResponseEntity<String> result =
          rest.getForEntity(
              "http://127.0.0.1:" + server.getAddress().getPort() + "/keys", String.class);
      assertThat(result.getStatusCode().value()).isEqualTo(302);
      assertThat(targetHits.get()).isZero();
    } finally {
      server.stop(0);
    }
  }

  @Test
  @DisplayName("無効時のnull Client IDと有効時の過大なClient IDを区別する")
  void clientIdBoundaries() {
    assertThat(
            FACTORY
                .getValidator()
                .validate(new GoogleAuthProperties(false, null, TIMEOUT, TIMEOUT)))
        .isEmpty();
    assertThat(
            FACTORY
                .getValidator()
                .validate(
                    new GoogleAuthProperties(
                        true, "a".repeat(256) + ".apps.googleusercontent.com", TIMEOUT, TIMEOUT)))
        .isNotEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "missing-iat",
        "missing-exp",
        "same-time",
        "before-iat",
        "expired",
        "future-iat",
        "future-nbf",
        "nbf-at-exp",
        "nbf-after-exp"
      })
  @DisplayName("Decoderの後段でも不正な時刻を拒否する")
  void defensiveTimeValidation(String scenario) {
    switch (scenario) {
      case "missing-iat" -> when(jwt.getIssuedAt()).thenReturn(null);
      case "missing-exp" -> when(jwt.getExpiresAt()).thenReturn(null);
      case "same-time" -> when(jwt.getExpiresAt()).thenReturn(NOW.minusSeconds(30));
      case "before-iat" -> when(jwt.getExpiresAt()).thenReturn(NOW.minusSeconds(31));
      case "expired" -> when(jwt.getExpiresAt()).thenReturn(NOW);
      case "future-iat" -> when(jwt.getIssuedAt()).thenReturn(NOW.plusSeconds(31));
      case "future-nbf" -> when(jwt.getNotBefore()).thenReturn(NOW.plusSeconds(31));
      case "nbf-at-exp" -> {
        when(jwt.getExpiresAt()).thenReturn(NOW.plusSeconds(10));
        when(jwt.getNotBefore()).thenReturn(NOW.plusSeconds(10));
      }
      case "nbf-after-exp" -> {
        when(jwt.getExpiresAt()).thenReturn(NOW.plusSeconds(10));
        when(jwt.getNotBefore()).thenReturn(NOW.plusSeconds(11));
      }
      default -> throw new AssertionError(scenario);
    }
    rejects(AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
  }

  @Test
  @DisplayName("Decoderの後段でもRS256以外のAlgorithmを拒否する")
  void defensiveAlgorithm() {
    when(jwt.getHeaders()).thenReturn(Map.of("alg", "HS256"));
    rejects(AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
  }

  @Test
  @DisplayName("過大なHosted Domainを拒否する")
  void longHostedDomain() {
    claims.put("email", "user@example.com");
    claims.put("hd", "a".repeat(254));
    rejects(AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"missing", "numeric", "blank", "control", "high-surrogate", "low-surrogate"})
  @DisplayName("不適切な表示名には既定値を使用する")
  void invalidName(String scenario) {
    switch (scenario) {
      case "missing" -> claims.remove("name");
      case "numeric" -> claims.put("name", 123);
      case "blank" -> claims.put("name", "   ");
      case "control" -> claims.put("name", "A\u0001B");
      case "high-surrogate" -> claims.put("name", "A" + (char) 0xD800 + "B");
      case "low-surrogate" -> claims.put("name", "A" + (char) 0xDFFF + "B");
      default -> throw new AssertionError(scenario);
    }
    assertThat(verifier.verify("a.b.c").displayName()).isEqualTo("Google User");
  }

  @Test
  @DisplayName("日本語・韓国語・補助文字を含む正常な表示名を維持する")
  void unicodeName() {
    claims.put("name", " 日本語 한글 " + new String(Character.toChars(0x1F600)) + " ");
    assertThat(verifier.verify("a.b.c").displayName())
        .isEqualTo("日本語 한글 " + new String(Character.toChars(0x1F600)));
  }

  @Test
  @DisplayName("中間例外に含まれる公開鍵取得障害を503として処理する")
  void nestedKeyFailure() {
    when(decoder.decode("a.b.c"))
        .thenThrow(
            new JwtException(
                "outer", new IllegalStateException("middle", new RestClientException("network"))));
    rejects(AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE);
  }

  @Test
  @DisplayName("深すぎる内部例外の原因探索を有限回で終了する")
  void boundedCauseTraversal() {
    RuntimeException cause = new RestClientException("deep");
    for (int i = 0; i < 17; i++) {
      cause = new IllegalStateException("nested", cause);
    }
    when(decoder.decode("a.b.c")).thenThrow(new JwtException("outer", cause));
    rejects(AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED);
  }
}
