package com.sisa.domain.auth.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.config.GoogleChallengeProperties;
import com.sisa.domain.auth.config.LoginCookieProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.global.error.BusinessException;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseCookie;
import org.springframework.mock.web.MockHttpServletRequest;

@DisplayName("Google Challenge Cookie・秘密値テスト")
class GoogleChallengeCookieTest {

  private final GoogleChallengeSecrets secrets = new GoogleChallengeSecrets();

  private final GoogleChallengeCookie cookies =
      new GoogleChallengeCookie(
          new LoginCookieProperties(true), new GoogleChallengeProperties(Duration.ofMinutes(5)));

  @Test
  @DisplayName("独立した正規形式の秘密値を生成しSHA-256でハッシュ化する")
  void secrets() {

    String one = secrets.generate();

    String two = secrets.generate();

    assertThat(GoogleChallengeSecrets.isValid(one)).isTrue();

    assertThat(GoogleChallengeSecrets.isValid(two)).isTrue();

    assertThat(one).isNotEqualTo(two);

    assertThat(secrets.hash(one))
        .matches("[0-9a-f]{64}")
        .isEqualTo(secrets.hash(one))
        .isNotEqualTo(secrets.hash(two));

    assertThat(GoogleChallengeSecrets.isValid(null)).isFalse();

    assertThatThrownBy(() -> secrets.hash("invalid")).isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Cookie属性と削除Cookieの属性を維持する")
  void attributes(boolean secure) {

    GoogleChallengeCookie factory =
        new GoogleChallengeCookie(
            new LoginCookieProperties(secure),
            new GoogleChallengeProperties(Duration.ofMinutes(5)));

    String id = secrets.generate();

    ResponseCookie cookie = factory.create(id);

    assertThat(cookie.getName()).isEqualTo("google_auth_challenge");

    assertThat(cookie.getValue()).isEqualTo(id);

    assertThat(cookie.getPath()).isEqualTo("/api/auth/google");

    assertThat(cookie.getDomain()).isNull();

    assertThat(cookie.isHttpOnly()).isTrue();

    assertThat(cookie.isSecure()).isEqualTo(secure);

    assertThat(cookie.getSameSite()).isEqualTo("Lax");

    assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofMinutes(5));

    ResponseCookie deletion = factory.createDeletionCookie();

    assertThat(deletion.getName()).isEqualTo(cookie.getName());

    assertThat(deletion.getPath()).isEqualTo(cookie.getPath());

    assertThat(deletion.getDomain()).isNull();

    assertThat(deletion.isHttpOnly()).isTrue();

    assertThat(deletion.isSecure()).isEqualTo(secure);

    assertThat(deletion.getSameSite()).isEqualTo("Lax");

    assertThat(deletion.getValue()).isEmpty();

    assertThat(deletion.getMaxAge()).isEqualTo(Duration.ZERO);
  }

  @Test
  @DisplayName("対象Cookieだけを読み取り他のCookieを無視する")
  void resolve() {

    String id = secrets.generate();

    MockHttpServletRequest request = new MockHttpServletRequest();

    request.setCookies(
        new Cookie("refresh_token", "other"), new Cookie("google_auth_challenge", id));

    assertThat(cookies.resolve(request)).isEqualTo(id);
  }

  @ParameterizedTest
  @ValueSource(strings = {"MISSING", "OTHER", "INVALID", "DUPLICATE"})
  @DisplayName("欠落・不正・重複Cookieを拒否する")
  void reject(String scenario) {

    MockHttpServletRequest request = new MockHttpServletRequest();

    switch (scenario) {
      case "OTHER" -> request.setCookies(new Cookie("refresh_token", secrets.generate()));

      case "INVALID" -> request.setCookies(new Cookie("google_auth_challenge", "invalid"));

      case "DUPLICATE" ->
          request.setCookies(
              new Cookie("google_auth_challenge", secrets.generate()),
              new Cookie("google_auth_challenge", secrets.generate()));

      default -> {}
    }

    assertThatThrownBy(() -> cookies.resolve(request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.GOOGLE_CHALLENGE_INVALID));
  }

  @Test
  @DisplayName("不正な秘密値からCookieを作成しない")
  void invalidCookie() {

    assertThatThrownBy(() -> cookies.create("invalid")).isInstanceOf(BusinessException.class);
  }
}
