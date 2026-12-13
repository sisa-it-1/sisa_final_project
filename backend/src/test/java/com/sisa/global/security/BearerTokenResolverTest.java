package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("Bearer Token抽出テスト")
class BearerTokenResolverTest {

  private static final String TOKEN = "exampleHeader.examplePayload.exampleSignature";

  private final BearerTokenResolver resolver = new BearerTokenResolver();

  @Test
  @DisplayName("Authorization Headerが存在しない場合は空を返す")
  void returnsEmptyWhenHeaderIsAbsent() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    assertThat(resolver.resolve(request)).isEmpty();
  }

  @Test
  @DisplayName("Authorization Headerを取得できない場合は拒否する")
  void rejectsUnavailableHeaders() {

    HttpServletRequest request = mock(HttpServletRequest.class);

    when(request.getHeaders(HttpHeaders.AUTHORIZATION)).thenReturn(null);

    assertInvalidToken(request);
  }

  @ParameterizedTest
  @ValueSource(strings = {"Bearer", "bearer", "BEARER", "bEaReR"})
  @DisplayName("Bearer Schemeの大文字と小文字を区別しない")
  void resolvesBearerSchemeIgnoringCase(String scheme) {

    MockHttpServletRequest request = createRequest(scheme + " " + TOKEN);

    assertThat(resolver.resolve(request)).contains(TOKEN);
  }

  @Test
  @DisplayName("Authorization Header名の大文字と小文字を区別しない")
  void resolvesCaseInsensitiveHeaderName() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.addHeader("authorization", "Bearer " + TOKEN);

    assertThat(resolver.resolve(request)).contains(TOKEN);
  }

  @Test
  @DisplayName("Bearer Schemeの後に複数の空白があっても抽出できる")
  void acceptsMultipleSpacesAfterScheme() {

    MockHttpServletRequest request = createRequest("Bearer    " + TOKEN);

    assertThat(resolver.resolve(request)).contains(TOKEN);
  }

  @Test
  @DisplayName("Base64 URL-safe形式の文字を含むTokenを取得できる")
  void acceptsBase64UrlCharacters() {

    String token = "Abc_123.Def-456.Ghi_789";

    MockHttpServletRequest request = createRequest("Bearer " + token);

    assertThat(resolver.resolve(request)).contains(token);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " ",
        "Bearer",
        "Bearer ",
        "Bearer    ",
        "Basic abcdef",
        "Digest abcdef",
        "Token aaa.bbb.ccc",
        "Beareraaa.bbb.ccc",
        "Bearer\taaa.bbb.ccc",
        " Bearer aaa.bbb.ccc",
        "Bearer aaa.bbb.ccc ",
        "Bearer aaa.bbb.ccc\t",
        "Bearer aaa .bbb.ccc",
        "Bearer aaa.bbb.ccc ddd.eee.fff",
        "Bearer aaa.bbb.ccc,Bearer ddd.eee.fff",
        "Bearer aaa.bbb.ccc, Bearer ddd.eee.fff"
      })
  @DisplayName("不正なAuthorization Headerを拒否する")
  void rejectsMalformedAuthorizationHeader(String header) {

    assertInvalidToken(createRequest(header));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "abc",
        "abc.def",
        "abc.def.ghi.jkl",
        ".abc.def",
        "abc..def",
        "abc.def.",
        "abc.def.ghi=",
        "abc.def.gh+i",
        "abc.def.gh/i",
        "abc.def.gh%i",
        "abc.def.日本語"
      })
  @DisplayName("JWTのCompact形式に適合しないTokenを拒否する")
  void rejectsInvalidJwtFormat(String token) {

    assertInvalidToken(createRequest("Bearer " + token));
  }

  @Test
  @DisplayName("複数のAuthorization Headerを拒否する")
  void rejectsMultipleAuthorizationHeaders() {

    MockHttpServletRequest request = createRequest("Bearer " + TOKEN);

    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer another.header.signature");

    assertInvalidToken(request);
  }

  @Test
  @DisplayName("同一Tokenでも複数Headerは拒否する")
  void rejectsDuplicatedAuthorizationHeaders() {

    MockHttpServletRequest request = createRequest("Bearer " + TOKEN);

    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN);

    assertInvalidToken(request);
  }

  @Test
  @DisplayName("4096文字のTokenを許可する")
  void acceptsMaximumTokenLength() {

    String token = "a".repeat(4092) + ".b.c";

    assertThat(token.length()).isEqualTo(4096);

    MockHttpServletRequest request = createRequest("Bearer " + token);

    assertThat(resolver.resolve(request)).contains(token);
  }

  @Test
  @DisplayName("4096文字を超えるTokenを拒否する")
  void rejectsOversizedToken() {

    String token = "a".repeat(4093) + ".b.c";

    assertThat(token.length()).isEqualTo(4097);

    assertInvalidToken(createRequest("Bearer " + token));
  }

  @Test
  @DisplayName("過大なAuthorization Headerを拒否する")
  void rejectsOversizedAuthorizationHeader() {

    String header = "Bearer" + " ".repeat(8192) + TOKEN;

    assertInvalidToken(createRequest(header));
  }

  @Test
  @DisplayName("Opaque Refresh Tokenを拒否する")
  void rejectsOpaqueRefreshToken() {

    String refreshToken = "a".repeat(43);

    assertInvalidToken(createRequest("Bearer " + refreshToken));
  }

  @Test
  @DisplayName("Query ParameterからTokenを取得しない")
  void ignoresQueryParameter() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setParameter("access_token", TOKEN);

    assertThat(resolver.resolve(request)).isEmpty();
  }

  @Test
  @DisplayName("Request BodyからTokenを取得しない")
  void ignoresRequestBody() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setContentType("application/json");

    request.setContent(
        """
        {
          "accessToken": "%s"
        }
        """
            .formatted(TOKEN)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));

    assertThat(resolver.resolve(request)).isEmpty();
  }

  @Test
  @DisplayName("CookieからAccess Tokenを取得しない")
  void ignoresCookies() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setCookies(
        new Cookie("access_token", TOKEN), new Cookie("refresh_token", "a".repeat(43)));

    assertThat(resolver.resolve(request)).isEmpty();
  }

  @Test
  @DisplayName("独自認証HeaderからTokenを取得しない")
  void ignoresCustomAuthenticationHeaders() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.addHeader("X-Access-Token", TOKEN);

    request.addHeader("X-Authorization", "Bearer " + TOKEN);

    assertThat(resolver.resolve(request)).isEmpty();
  }

  @Test
  @DisplayName("Authorization Headerを優先し他の取得元を無視する")
  void usesOnlyAuthorizationHeader() {

    MockHttpServletRequest request = createRequest("Bearer " + TOKEN);

    request.setParameter("access_token", "another.header.signature");

    request.setCookies(new Cookie("access_token", "different.header.signature"));

    assertThat(resolver.resolve(request)).contains(TOKEN);
  }

  @Test
  @DisplayName("不正なTokenの原文を例外メッセージに含めない")
  void doesNotExposeTokenInExceptionMessage() {

    String sensitiveToken = "sensitive-token-value";

    MockHttpServletRequest request = createRequest("Bearer " + sensitiveToken);

    assertThatThrownBy(() -> resolver.resolve(request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.ACCESS_TOKEN_INVALID);

              assertThat(exception.getMessage()).doesNotContain(sensitiveToken);
            });
  }

  private static MockHttpServletRequest createRequest(String authorizationHeader) {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.addHeader(HttpHeaders.AUTHORIZATION, authorizationHeader);

    return request;
  }

  private void assertInvalidToken(HttpServletRequest request) {

    assertThatThrownBy(() -> resolver.resolve(request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.ACCESS_TOKEN_INVALID));
  }
}
