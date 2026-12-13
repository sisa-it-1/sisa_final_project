package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.user.entity.UserStatus;
import java.security.Principal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("認証済み会員Principalテスト")
class AuthenticatedUserTest {

  private static final Long USER_ID = 1L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  @Test
  @DisplayName("正常な認証済み会員情報を生成できる")
  void createsAuthenticatedUser() {

    AuthenticatedUser user = createAuthenticatedUser();

    assertThat(user.userId()).isEqualTo(USER_ID);

    assertThat(user.email()).isEqualTo(EMAIL);

    assertThat(user.displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(user.status()).isEqualTo(UserStatus.ACTIVE);
  }

  @Test
  @DisplayName("Principalの名前には会員IDを使用する")
  void usesUserIdAsPrincipalName() {

    Principal principal = createAuthenticatedUser();

    assertThat(principal.getName()).isEqualTo(USER_ID.toString());
  }

  @Test
  @DisplayName("会員IDがnullの場合は生成できない")
  void rejectsNullUserId() {

    assertThatThrownBy(() -> new AuthenticatedUser(null, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("正の整数ではない会員IDを拒否する")
  void rejectsInvalidUserId(long userId) {

    assertThatThrownBy(() -> new AuthenticatedUser(userId, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "   ", "\t", "\n"})
  @DisplayName("メールアドレスが空の場合は生成できない")
  void rejectsBlankEmail(String email) {

    assertThatThrownBy(() -> new AuthenticatedUser(USER_ID, email, DISPLAY_NAME, UserStatus.ACTIVE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "   ", "\t", "\n"})
  @DisplayName("表示名が空の場合は生成できない")
  void rejectsBlankDisplayName(String displayName) {

    assertThatThrownBy(() -> new AuthenticatedUser(USER_ID, EMAIL, displayName, UserStatus.ACTIVE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"PENDING", "SUSPENDED"})
  @DisplayName("ACTIVE以外の会員状態を拒否する")
  void rejectsInactiveUser(UserStatus status) {

    assertThatThrownBy(() -> new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, status))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("会員状態がnullの場合は生成できない")
  void rejectsNullStatus() {

    assertThatThrownBy(() -> new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("文字列表現に会員の個人情報を含めない")
  void redactsPersonalInformation() {

    AuthenticatedUser user = createAuthenticatedUser();

    assertThat(user.toString())
        .isEqualTo("AuthenticatedUser[REDACTED]")
        .doesNotContain(EMAIL)
        .doesNotContain(DISPLAY_NAME);
  }

  @Test
  @DisplayName("同一の会員情報は等価なPrincipalとして扱う")
  void supportsValueEquality() {

    AuthenticatedUser first = createAuthenticatedUser();

    AuthenticatedUser second = createAuthenticatedUser();

    assertThat(first).isEqualTo(second);

    assertThat(first.hashCode()).isEqualTo(second.hashCode());
  }

  @Test
  @DisplayName("異なる会員IDを持つPrincipalを区別する")
  void distinguishesDifferentUsers() {

    AuthenticatedUser first = createAuthenticatedUser();

    AuthenticatedUser second = new AuthenticatedUser(2L, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

    assertThat(first).isNotEqualTo(second);
  }

  private static AuthenticatedUser createAuthenticatedUser() {

    return new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);
  }
}
