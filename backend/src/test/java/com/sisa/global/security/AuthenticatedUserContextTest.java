package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.user.entity.UserStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;

@DisplayName("認証済み会員のTenant Contextテスト")
class AuthenticatedUserContextTest {

  private static final Long USER_ID = 42L;

  private static final String EMAIL = "user@example.com";

  private static final String DISPLAY_NAME = "テストユーザー";

  @Test
  @DisplayName("既存の生成契約ではACCOUNT Scopeを使用する")
  void preservesExistingConstructor() {

    AuthenticatedUser user = new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE);

    assertThat(user.scope()).isEqualTo(AuthScope.ACCOUNT);

    assertThat(user.tenantId()).isNull();

    assertThat(user.tenantContext()).isEqualTo(TenantContext.account());

    assertThat(user).isEqualTo(createUser(TenantContext.account()));
  }

  @Test
  @DisplayName("ACCOUNT Scopeでは会社コンテキストを要求できない")
  void enforcesAccountScope() {

    AuthenticatedUser user = createUser(TenantContext.account());

    assertThat(user.scope()).isEqualTo(AuthScope.ACCOUNT);

    assertThat(user.tenantId()).isNull();

    assertThatCode(user::requireAccountScope).doesNotThrowAnyException();

    assertThatThrownBy(user::requireTenantId)
        .isInstanceOf(AccessDeniedException.class)
        .hasMessage("TENANT scope is required.");
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("TENANT Scopeでは選択中の会社IDを取得できる")
  void enforcesTenantScope(long tenantId) {

    AuthenticatedUser user = createUser(TenantContext.tenant(tenantId));

    assertThat(user.scope()).isEqualTo(AuthScope.TENANT);

    assertThat(user.tenantId()).isEqualTo(tenantId);

    assertThat(user.requireTenantId()).isEqualTo(tenantId);

    assertThat(user.getName()).isEqualTo(USER_ID.toString());

    assertThatThrownBy(user::requireAccountScope)
        .isInstanceOf(AccessDeniedException.class)
        .hasMessage("ACCOUNT scope is required.");
  }

  @Test
  @DisplayName("認証コンテキストがnullの場合は生成を拒否する")
  void rejectsNullContext() {

    assertThatThrownBy(() -> createUser(null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Tenant context must not be null.");
  }

  @Test
  @DisplayName("同一会員でも異なる会社コンテキストを区別する")
  void distinguishesDifferentContexts() {

    AuthenticatedUser account = createUser(TenantContext.account());

    AuthenticatedUser firstTenant = createUser(TenantContext.tenant(101L));

    AuthenticatedUser secondTenant = createUser(TenantContext.tenant(102L));

    assertThat(account).isNotEqualTo(firstTenant);

    assertThat(firstTenant).isNotEqualTo(secondTenant);

    assertThat(firstTenant).isEqualTo(createUser(TenantContext.tenant(101L)));

    assertThat(firstTenant.hashCode()).isEqualTo(createUser(TenantContext.tenant(101L)).hashCode());
  }

  @Test
  @DisplayName("文字列表現に会員情報および会社情報を含めない")
  void redactsPrincipalInformation() {

    AuthenticatedUser user = createUser(TenantContext.tenant(987654321L));

    assertThat(user.toString())
        .isEqualTo("AuthenticatedUser[REDACTED]")
        .doesNotContain(EMAIL, DISPLAY_NAME, USER_ID.toString(), "987654321");
  }

  private static AuthenticatedUser createUser(TenantContext tenantContext) {

    return new AuthenticatedUser(USER_ID, EMAIL, DISPLAY_NAME, UserStatus.ACTIVE, tenantContext);
  }
}
