package com.sisa.domain.auth.dto.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.TenantContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("Refresh Token更新レスポンスの単体テスト")
class RefreshResponseTest {

  private static final String ACCESS_TOKEN = "test-refresh-access-token";

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final long EXPIRES_IN = 899L;

  private final JsonMapper jsonMapper = JsonMapper.builder().build();

  private final LoginUserResponse user =
      new LoginUserResponse(1L, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

  private final RefreshResponse response =
      new RefreshResponse(ACCESS_TOKEN, "Bearer", EXPIRES_IN, user, TenantContext.account());

  @Test
  @DisplayName("Refreshレスポンスの各項目を取得する")
  void returnsRefreshResponseInformation() {

    assertThat(response.accessToken()).isEqualTo(ACCESS_TOKEN);

    assertThat(response.tokenType()).isEqualTo("Bearer");

    assertThat(response.expiresIn()).isEqualTo(EXPIRES_IN);

    assertThat(response.scope()).isEqualTo(AuthScope.ACCOUNT);

    assertThat(response.tenantId()).isNull();

    assertThat(response.user()).isSameAs(user);

    assertThat(response.user().userId()).isEqualTo(1L);

    assertThat(response.user().email()).isEqualTo(EMAIL);

    assertThat(response.user().displayName()).isEqualTo(DISPLAY_NAME);

    assertThat(response.user().status()).isEqualTo(UserStatus.ACTIVE);
  }

  @Test
  @DisplayName("ログインレスポンスと同じJSON構造を使用する")
  void serializesExpectedJson() {

    String json = jsonMapper.writeValueAsString(response);

    JsonNode root = jsonMapper.readTree(json);

    LoginResponse loginResponse =
        new LoginResponse(ACCESS_TOKEN, "Bearer", EXPIRES_IN, user, TenantContext.account());

    JsonNode loginRoot = jsonMapper.readTree(jsonMapper.writeValueAsString(loginResponse));

    assertThat(root).isEqualTo(loginRoot);

    assertThat(root.isObject()).isTrue();

    assertThat(root.size()).isEqualTo(6);

    assertThat(root.path("scope").stringValue()).isEqualTo("ACCOUNT");

    assertThat(root.has("tenantId")).isTrue();

    assertThat(root.path("tenantId").isNull()).isTrue();

    assertThat(root.has("tenantContext")).isFalse();

    assertThat(root.has("sid")).isFalse();

    assertThat(root.path("accessToken").stringValue()).isEqualTo(ACCESS_TOKEN);

    assertThat(root.path("tokenType").stringValue()).isEqualTo("Bearer");

    assertThat(root.path("expiresIn").longValue()).isEqualTo(EXPIRES_IN);

    JsonNode userNode = root.path("user");

    assertThat(userNode.isObject()).isTrue();

    assertThat(userNode.size()).isEqualTo(4);

    assertThat(userNode.path("userId").longValue()).isEqualTo(1L);

    assertThat(userNode.path("email").stringValue()).isEqualTo(EMAIL);

    assertThat(userNode.path("displayName").stringValue()).isEqualTo(DISPLAY_NAME);

    assertThat(userNode.path("status").stringValue()).isEqualTo("ACTIVE");

    assertThat(json)
        .doesNotContain(
            "\"refreshToken\"",
            "\"refreshTokenCookie\"",
            "\"refresh_token\"",
            "\"password\"",
            "\"passwordHash\"",
            "\"familyId\"",
            "\"tokenHash\"");
  }

  @Test
  @DisplayName("toStringにAccess Tokenや会員情報を含めない")
  void doesNotExposeSensitiveInformation() {

    assertThat(response.toString())
        .isEqualTo("RefreshResponse[REDACTED]")
        .doesNotContain(ACCESS_TOKEN, EMAIL, DISPLAY_NAME);
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("TENANT Scopeの会社IDを文字列として返す")
  void serializesTenantContext(long tenantId) {

    RefreshResponse tenantResponse =
        new RefreshResponse(
            ACCESS_TOKEN, "Bearer", EXPIRES_IN, user, TenantContext.tenant(tenantId));

    JsonNode root = jsonMapper.readTree(jsonMapper.writeValueAsString(tenantResponse));

    assertThat(root.size()).isEqualTo(6);

    assertThat(tenantResponse.scope()).isEqualTo(AuthScope.TENANT);

    assertThat(tenantResponse.tenantId()).isEqualTo(Long.toString(tenantId));

    assertThat(root.path("scope").stringValue()).isEqualTo("TENANT");

    assertThat(root.path("tenantId").stringValue()).isEqualTo(Long.toString(tenantId));

    assertThat(root.has("tenantContext")).isFalse();

    assertThat(root.has("sid")).isFalse();

    assertThat(root.has("sessionId")).isFalse();

    assertThat(tenantResponse.toString()).isEqualTo("RefreshResponse[REDACTED]");
  }

  @Test
  @DisplayName("認証コンテキストの欠落を拒否する")
  void rejectsMissingTenantContext() {

    assertThatThrownBy(() -> new RefreshResponse(ACCESS_TOKEN, "Bearer", EXPIRES_IN, user, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("Tenant context must not be null.");
  }
}
