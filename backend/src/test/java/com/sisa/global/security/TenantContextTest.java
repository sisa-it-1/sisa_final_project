package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("認証コンテキストの単体テスト")
class TenantContextTest {

  @Test
  @DisplayName("ACCOUNT Scopeでは会社IDを保持しない")
  void createsAccountContext() {

    TenantContext context = TenantContext.account();

    assertThat(context.scope()).isEqualTo(AuthScope.ACCOUNT);

    assertThat(context.tenantId()).isNull();

    assertThat(context).isEqualTo(new TenantContext(AuthScope.ACCOUNT, null));
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("TENANT Scopeでは正のLong範囲の会社IDを許可する")
  void createsTenantContext(long tenantId) {

    TenantContext context = TenantContext.tenant(tenantId);

    assertThat(context.scope()).isEqualTo(AuthScope.TENANT);

    assertThat(context.tenantId()).isEqualTo(tenantId);

    assertThat(context).isEqualTo(new TenantContext(AuthScope.TENANT, tenantId));
  }

  @Test
  @DisplayName("認証Scopeがnullの場合は生成を拒否する")
  void rejectsNullScope() {

    assertThatThrownBy(() -> new TenantContext(null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L, 1L, Long.MAX_VALUE})
  @DisplayName("ACCOUNT Scopeに会社IDを設定できない")
  void rejectsAccountContextWithTenantId(long tenantId) {

    assertThatThrownBy(() -> new TenantContext(AuthScope.ACCOUNT, tenantId))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("TENANT Scopeでは会社IDの欠落を拒否する")
  void rejectsMissingTenantId() {

    assertThatThrownBy(() -> TenantContext.tenant(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("正の整数ではない会社IDを拒否する")
  void rejectsInvalidTenantId(long tenantId) {

    assertThatThrownBy(() -> TenantContext.tenant(tenantId))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("異なる認証Scopeおよび会社IDを区別する")
  void distinguishesDifferentContexts() {

    TenantContext account = TenantContext.account();

    TenantContext firstTenant = TenantContext.tenant(101L);

    TenantContext secondTenant = TenantContext.tenant(102L);

    assertThat(account).isNotEqualTo(firstTenant);

    assertThat(firstTenant).isNotEqualTo(secondTenant);

    assertThat(firstTenant).isEqualTo(TenantContext.tenant(101L));

    assertThat(firstTenant.hashCode()).isEqualTo(TenantContext.tenant(101L).hashCode());
  }
}
