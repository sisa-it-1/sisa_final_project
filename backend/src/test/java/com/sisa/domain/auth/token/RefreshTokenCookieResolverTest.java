package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("Refresh Token Cookie取得および形式検証テスト")
class RefreshTokenCookieResolverTest {

  private static final String COOKIE_NAME = "refresh_token";

  private static final String VALID_TOKEN = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String ANOTHER_TOKEN = "A".repeat(43);

  private final RefreshTokenCookieResolver resolver = new RefreshTokenCookieResolver();

  @ParameterizedTest
  @MethodSource("validTokens")
  @DisplayName("正規のRefresh Token CookieからTokenを取得する")
  void resolvesValidToken(String token) {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setCookies(new Cookie(COOKIE_NAME, token));

    assertThat(resolver.resolve(request)).isEqualTo(token);
  }

  @Test
  @DisplayName("他のCookieと共存するRefresh Tokenを取得する")
  void resolvesTokenAlongsideOtherCookies() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setCookies(
        new Cookie("XSRF-TOKEN", "csrf-token"),
        new Cookie(COOKIE_NAME, VALID_TOKEN),
        new Cookie("JSESSIONID", "session-id"),
        new Cookie("REFRESH_TOKEN", ANOTHER_TOKEN),
        new Cookie("language", "ja"));

    assertThat(resolver.resolve(request)).isEqualTo(VALID_TOKEN);
  }

  @Test
  @DisplayName("Cookieが存在しない場合は拒否する")
  void rejectsMissingCookies() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    assertInvalidToken(request);
  }

  @Test
  @DisplayName("Cookie配列が空の場合は拒否する")
  void rejectsEmptyCookieArray() {

    HttpServletRequest request = requestWithCookies();

    assertInvalidToken(request);
  }

  @Test
  @DisplayName("他のCookieのみ存在する場合は拒否する")
  void rejectsMissingRefreshTokenCookie() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setCookies(
        new Cookie("XSRF-TOKEN", VALID_TOKEN),
        new Cookie("JSESSIONID", VALID_TOKEN),
        new Cookie("access_token", VALID_TOKEN));

    assertInvalidToken(request);
  }

  @Test
  @DisplayName("Cookie名の大文字と小文字を区別する")
  void rejectsIncorrectCookieNameCase() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setCookies(new Cookie("REFRESH_TOKEN", VALID_TOKEN));

    assertInvalidToken(request);
  }

  @ParameterizedTest
  @MethodSource("invalidTokens")
  @DisplayName("不正な形式のRefresh Token Cookieを拒否する")
  void rejectsInvalidTokenFormat(String token) {

    HttpServletRequest request = requestWithCookies(new Cookie(COOKIE_NAME, token));

    assertInvalidToken(request);
  }

  @ParameterizedTest
  @MethodSource("duplicateCookieValues")
  @DisplayName("値にかかわらず同名Cookieが複数存在する場合は拒否する")
  void rejectsDuplicateRefreshTokenCookies(String firstValue, String secondValue) {

    HttpServletRequest request =
        requestWithCookies(
            new Cookie(COOKIE_NAME, firstValue),
            new Cookie("XSRF-TOKEN", "csrf-token"),
            new Cookie(COOKIE_NAME, secondValue));

    assertInvalidToken(request);
  }

  @Test
  @DisplayName("Authorization HeaderをRefresh Tokenの取得元としない")
  void rejectsAuthorizationHeaderOnly() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + VALID_TOKEN);

    assertInvalidToken(request);
  }

  @Test
  @DisplayName("Request BodyやQuery ParameterをTokenの取得元としない")
  void rejectsRequestBodyAndQueryParameterOnly() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setMethod("POST");

    request.setContentType("application/json");

    request.setContent(
        ("{\"refreshToken\":\"" + VALID_TOKEN + "\"}").getBytes(StandardCharsets.UTF_8));

    request.setQueryString("refresh_token=" + VALID_TOKEN);

    request.setParameter("refresh_token", VALID_TOKEN);

    request.setParameter("refreshToken", VALID_TOKEN);

    assertInvalidToken(request);
  }

  @Test
  @DisplayName("不正なAuthorization Headerが存在しても有効なCookieからTokenを取得する")
  void ignoresAuthorizationHeaderWhenCookieIsValid() {

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setCookies(new Cookie(COOKIE_NAME, VALID_TOKEN));

    request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer invalid-access-token");

    assertThat(resolver.resolve(request)).isEqualTo(VALID_TOKEN);
  }

  @Test
  @DisplayName("Cookie以外のリクエスト情報にアクセスしない")
  void accessesOnlyRequestCookies() {

    HttpServletRequest request = requestWithCookies(new Cookie(COOKIE_NAME, VALID_TOKEN));

    assertThat(resolver.resolve(request)).isEqualTo(VALID_TOKEN);

    verify(request).getCookies();

    verifyNoMoreInteractions(request);
  }

  private static HttpServletRequest requestWithCookies(Cookie... cookies) {

    HttpServletRequest request = mock(HttpServletRequest.class);

    when(request.getCookies()).thenReturn(cookies);

    return request;
  }

  private static void assertInvalidToken(HttpServletRequest request) {

    assertThatThrownBy(() -> new RefreshTokenCookieResolver().resolve(request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID);

              assertThat(exception.getMessage())
                  .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID.getMessage());

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString()).doesNotContain(VALID_TOKEN, ANOTHER_TOKEN);
            });
  }

  private static Stream<String> validTokens() {

    return Stream.of(VALID_TOKEN, ANOTHER_TOKEN, "_".repeat(42) + "8", "-".repeat(42) + "A");
  }

  private static Stream<String> invalidTokens() {

    return Stream.of(
        null,
        "",
        " ",
        "\t",
        VALID_TOKEN + "=",
        "A".repeat(42),
        "A".repeat(44),
        "+" + VALID_TOKEN.substring(1),
        "/" + VALID_TOKEN.substring(1),
        " " + VALID_TOKEN.substring(1),
        VALID_TOKEN + " ",
        "\t" + VALID_TOKEN.substring(1),
        "\n" + VALID_TOKEN.substring(1),
        "あ" + VALID_TOKEN.substring(1),
        VALID_TOKEN.substring(0, 42) + "9",
        "header.payload.signature");
  }

  private static Stream<Arguments> duplicateCookieValues() {

    return Stream.of(
        Arguments.of(VALID_TOKEN, VALID_TOKEN),
        Arguments.of(VALID_TOKEN, ANOTHER_TOKEN),
        Arguments.of(VALID_TOKEN, ""),
        Arguments.of("", VALID_TOKEN),
        Arguments.of(null, VALID_TOKEN));
  }
}
