package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.auth.config.AuthRateLimitProperties;
import com.sisa.domain.auth.config.AuthRateLimitProperties.EndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("クライアントIPアドレス解決テスト")
class ClientIpResolverTest {

  private static final String SECRET = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";

  private static final String TRUSTED_PROXY = "172.30.54.10";

  private static final String CLIENT_IP = "192.0.2.50";

  private static final EndpointPolicy POLICY =
      new EndpointPolicy(
          new LimitPolicy(10, Duration.ofMinutes(1)), new LimitPolicy(5, Duration.ofMinutes(10)));

  private ClientIpResolver resolver;

  @BeforeEach
  void setUp() {
    resolver = createResolver(List.of(TRUSTED_PROXY));
  }

  @Test
  @DisplayName("直接アクセス時はRemote Addressを使用する")
  void usesRemoteAddressForDirectRequest() {

    MockHttpServletRequest request = createRequest(CLIENT_IP);

    assertThat(resolver.resolve(request)).isEqualTo(CLIENT_IP);
  }

  @Test
  @DisplayName("信頼できるProxyのX-Real-IPを使用する")
  void acceptsRealIpFromTrustedProxy() {

    MockHttpServletRequest request = createRequest(TRUSTED_PROXY);

    request.addHeader("X-Real-IP", CLIENT_IP);

    assertThat(resolver.resolve(request)).isEqualTo(CLIENT_IP);
  }

  @Test
  @DisplayName("信頼できない接続元のX-Real-IPを無視する")
  void ignoresRealIpFromUntrustedProxy() {

    MockHttpServletRequest request = createRequest(CLIENT_IP);

    request.addHeader("X-Real-IP", "198.51.100.10");

    assertThat(resolver.resolve(request)).isEqualTo(CLIENT_IP);
  }

  @Test
  @DisplayName("信頼できない接続元のX-Forwarded-Forを無視する")
  void ignoresUntrustedForwardedFor() {

    MockHttpServletRequest request = createRequest(CLIENT_IP);

    request.addHeader("X-Forwarded-For", "198.51.100.10");

    assertThat(resolver.resolve(request)).isEqualTo(CLIENT_IP);
  }

  @Test
  @DisplayName("Proxy設定がない場合は転送ヘッダーを無視する")
  void ignoresHeadersWhenNoProxyIsTrusted() {

    ClientIpResolver resolver = createResolver(List.of());

    MockHttpServletRequest request = createRequest(TRUSTED_PROXY);

    request.addHeader("X-Real-IP", CLIENT_IP);

    assertThat(resolver.resolve(request)).isEqualTo(TRUSTED_PROXY);
  }

  @Test
  @DisplayName("X-Real-IPがない場合はRemote Addressを使用する")
  void fallsBackWhenRealIpIsMissing() {

    MockHttpServletRequest request = createRequest(TRUSTED_PROXY);

    assertThat(resolver.resolve(request)).isEqualTo(TRUSTED_PROXY);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " ",
        "localhost",
        "example.com",
        "999.999.999.999",
        "192.0.2.50,198.51.100.10",
        "192.0.2.50:8080"
      })
  @DisplayName("不正なX-Real-IPを無視する")
  void ignoresInvalidRealIp(String invalidIp) {

    MockHttpServletRequest request = createRequest(TRUSTED_PROXY);

    request.addHeader("X-Real-IP", invalidIp);

    assertThat(resolver.resolve(request)).isEqualTo(TRUSTED_PROXY);
  }

  @Test
  @DisplayName("重複するX-Real-IPヘッダーを無視する")
  void ignoresDuplicateRealIpHeaders() {

    MockHttpServletRequest request = createRequest(TRUSTED_PROXY);

    request.addHeader("X-Real-IP", CLIENT_IP);
    request.addHeader("X-Real-IP", "198.51.100.10");

    assertThat(resolver.resolve(request)).isEqualTo(TRUSTED_PROXY);
  }

  @Test
  @DisplayName("信頼できるProxyでもX-Forwarded-ForのみではIPを変更しない")
  void doesNotUseForwardedForInsteadOfRealIp() {

    MockHttpServletRequest request = createRequest(TRUSTED_PROXY);

    request.addHeader("X-Forwarded-For", CLIENT_IP);

    assertThat(resolver.resolve(request)).isEqualTo(TRUSTED_PROXY);
  }

  @Test
  @DisplayName("IPv6アドレスの異なる表記を同一に正規化する")
  void normalizesEquivalentIpv6Addresses() {

    MockHttpServletRequest compressed = createRequest("2001:db8::1");

    MockHttpServletRequest expanded = createRequest("2001:0db8:0000:0000:0000:0000:0000:0001");

    assertThat(resolver.resolve(compressed)).isEqualTo(resolver.resolve(expanded));
  }

  @Test
  @DisplayName("IPv4-mapped IPv6をIPv4と同一に扱う")
  void normalizesIpv4MappedIpv6() {

    MockHttpServletRequest ipv4 = createRequest(CLIENT_IP);

    MockHttpServletRequest mappedIpv6 = createRequest("::ffff:192.0.2.50");

    assertThat(resolver.resolve(ipv4)).isEqualTo(resolver.resolve(mappedIpv6));
  }

  private static ClientIpResolver createResolver(List<String> trustedProxies) {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(SECRET, trustedProxies, POLICY, POLICY, POLICY);

    return new ClientIpResolver(properties);
  }

  private static MockHttpServletRequest createRequest(String remoteAddress) {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setRemoteAddr(remoteAddress);

    return request;
  }
}
