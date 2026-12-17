package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.auth.dto.response.LoginUserResponse;
import com.sisa.domain.auth.dto.response.RefreshResponse;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.TenantContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseCookie;

@DisplayName("Refresh Service結果モデルの単体テスト")
class RefreshResultTest {

  private static final String ACCESS_TOKEN = "test-access-token";

  private static final String REFRESH_TOKEN = "test-refresh-token";

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private final LoginUserResponse user =
      new LoginUserResponse(1L, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

  private final RefreshResponse response =
      new RefreshResponse(ACCESS_TOKEN, "Bearer", 899L, user, TenantContext.account());

  private final ResponseCookie refreshTokenCookie =
      ResponseCookie.from("refresh_token", REFRESH_TOKEN)
          .httpOnly(true)
          .secure(true)
          .sameSite("Lax")
          .path("/api/auth")
          .maxAge(3600)
          .build();

  private final RefreshResult result = new RefreshResult(response, refreshTokenCookie);

  @Test
  @DisplayName("レスポンスBodyとRefresh Token Cookieを個別に保持する")
  void retainsResponseAndCookie() {

    assertThat(result.response()).isSameAs(response);

    assertThat(result.refreshTokenCookie()).isSameAs(refreshTokenCookie);

    assertThat(result.response().accessToken()).isEqualTo(ACCESS_TOKEN);

    assertThat(result.response().user()).isSameAs(user);

    assertThat(result.refreshTokenCookie().getName()).isEqualTo("refresh_token");

    assertThat(result.refreshTokenCookie().getValue()).isEqualTo(REFRESH_TOKEN);
  }

  @Test
  @DisplayName("toStringにAccess TokenやCookie原文を含めない")
  void doesNotExposeSensitiveInformation() {

    assertThat(result.toString())
        .isEqualTo("RefreshResult[REDACTED]")
        .doesNotContain(
            ACCESS_TOKEN, REFRESH_TOKEN, EMAIL, DISPLAY_NAME, refreshTokenCookie.toString());
  }
}
