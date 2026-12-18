package com.sisa.domain.auth.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.config.AuthRateLimitProperties;
import com.sisa.domain.auth.config.AuthRateLimitProperties.EndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.IpOnlyEndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Rate Limiting識別子HMACの単体テスト")
class RateLimitIdentifierHasherTest {

  private static final String SECRET = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";

  private static final String EMAIL = "user@example.com";

  private static final EndpointPolicy POLICY =
      new EndpointPolicy(
          new LimitPolicy(10, Duration.ofMinutes(1)), new LimitPolicy(5, Duration.ofMinutes(10)));

  private static final IpOnlyEndpointPolicy REFRESH_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(60, Duration.ofMinutes(1)));

  private static final IpOnlyEndpointPolicy TENANT_CONTEXT_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(30, Duration.ofMinutes(1)));

  private static final IpOnlyEndpointPolicy LOGOUT_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(60, Duration.ofMinutes(1)));

  private RateLimitIdentifierHasher hasher;

  @BeforeEach
  void setUp() {

    hasher = createHasher(SECRET);
  }

  @Test
  @DisplayName("既知のHMAC-SHA256計算結果と一致する")
  void matchesKnownHmacValue() {

    String result = hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL);

    assertThat(result)
        .isEqualTo("80ef19dd1a730432ec5826bb8c98acfb375bf21d75b734df09e963c0bfaab3f5");
  }

  @Test
  @DisplayName("HMACは64文字の小文字16進数になる")
  void generatesHexadecimalHash() {

    String result = hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL);

    assertThat(result).matches("[0-9a-f]{64}").doesNotContain(EMAIL);
  }

  @Test
  @DisplayName("同じ入力値から常に同じHMACを生成する")
  void generatesDeterministicHash() {

    String first = hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL);

    String second = hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL);

    assertThat(first).isEqualTo(second);
  }

  @Test
  @DisplayName("異なる識別子から異なるHMACを生成する")
  void separatesDifferentIdentifiers() {

    String first =
        hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, "user1@example.com");

    String second =
        hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, "user2@example.com");

    assertThat(first).isNotEqualTo(second);
  }

  @Test
  @DisplayName("すべてのAPIと制限種別でHMACを分離する")
  void separatesAllEndpointsAndScopes() {

    Set<String> hashes = new HashSet<>();

    for (AuthRateLimitEndpoint endpoint : AuthRateLimitEndpoint.values()) {

      for (RateLimitScope scope : RateLimitScope.values()) {

        hashes.add(hasher.hash(endpoint, scope, EMAIL));
      }
    }

    assertThat(hashes)
        .hasSize(AuthRateLimitEndpoint.values().length * RateLimitScope.values().length);
  }

  @Test
  @DisplayName("秘密鍵が異なる場合は異なるHMACを生成する")
  void separatesDifferentSecrets() {

    String anotherSecret = Base64.getEncoder().encodeToString(new byte[32]);

    RateLimitIdentifierHasher anotherHasher = createHasher(anotherSecret);

    String first = hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL);

    String second = anotherHasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL);

    assertThat(first).isNotEqualTo(second);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 16, 31})
  @DisplayName("32バイト未満のHMAC秘密鍵を拒否する")
  void rejectsShortSecret(int length) {

    String secret = Base64.getEncoder().encodeToString(new byte[length]);

    assertThatThrownBy(() -> createHasher(secret)).isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {32, 33, 64})
  @DisplayName("32バイト以上のHMAC秘密鍵を許可する")
  void acceptsValidSecretLength(int length) {

    String secret = Base64.getEncoder().encodeToString(new byte[length]);

    String result =
        createHasher(secret).hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL);

    assertThat(result).matches("[0-9a-f]{64}");
  }

  @ParameterizedTest
  @ValueSource(strings = {"invalid-secret!", "%%%%", " "})
  @DisplayName("不正なBase64形式の秘密鍵を拒否する")
  void rejectsInvalidBase64Secret(String secret) {

    assertThatThrownBy(() -> createHasher(secret)).isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "   ", "\t", "\n"})
  @DisplayName("空白または存在しない識別子を拒否する")
  void rejectsInvalidIdentifier(String identifier) {

    assertThatThrownBy(
            () -> hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, identifier))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("APIが指定されていない場合は拒否する")
  void rejectsNullEndpoint() {

    assertThatThrownBy(() -> hasher.hash(null, RateLimitScope.EMAIL, EMAIL))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("制限種別が指定されていない場合は拒否する")
  void rejectsNullScope() {

    assertThatThrownBy(() -> hasher.hash(AuthRateLimitEndpoint.SIGNUP, null, EMAIL))
        .isInstanceOf(NullPointerException.class);
  }

  private RateLimitIdentifierHasher createHasher(String secret) {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            secret,
            List.of(),
            POLICY,
            POLICY,
            POLICY,
            POLICY,
            REFRESH_POLICY,
            REFRESH_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);
    return new RateLimitIdentifierHasher(properties);
  }
}
