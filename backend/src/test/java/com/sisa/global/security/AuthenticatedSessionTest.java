package com.sisa.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("認証済みセッション情報テスト")
class AuthenticatedSessionTest {

  private static final UUID SESSION_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  @Test
  @DisplayName("ACCOUNTのセッション情報を保持する")
  void createsAccountSession() {

    AuthenticatedSession session =
        new AuthenticatedSession(1L, SESSION_ID, TenantContext.account());

    assertThat(session.userId()).isEqualTo(1L);
    assertThat(session.sessionId()).isEqualTo(SESSION_ID);
    assertThat(session.tenantContext()).isEqualTo(TenantContext.account());
  }

  @Test
  @DisplayName("TENANTのセッション情報を保持する")
  void createsTenantSession() {

    TenantContext context = TenantContext.tenant(Long.MAX_VALUE);
    AuthenticatedSession session = new AuthenticatedSession(Long.MAX_VALUE, SESSION_ID, context);

    assertThat(session.userId()).isEqualTo(Long.MAX_VALUE);
    assertThat(session.sessionId()).isEqualTo(SESSION_ID);
    assertThat(session.tenantContext()).isEqualTo(context);
  }

  @Test
  @DisplayName("会員IDのnullを拒否する")
  void rejectsNullUserId() {

    assertThatThrownBy(() -> new AuthenticatedSession(null, SESSION_ID, TenantContext.account()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("正の整数ではない会員IDを拒否する")
  void rejectsInvalidUserId(long userId) {

    assertThatThrownBy(() -> new AuthenticatedSession(userId, SESSION_ID, TenantContext.account()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("セッションIDのnullを拒否する")
  void rejectsNullSessionId() {

    assertThatThrownBy(() -> new AuthenticatedSession(1L, null, TenantContext.account()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("認証コンテキストのnullを拒否する")
  void rejectsNullContext() {

    assertThatThrownBy(() -> new AuthenticatedSession(1L, SESSION_ID, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("文字列表現にセッション識別情報を含めない")
  void redactsSessionInformation() {

    AuthenticatedSession session =
        new AuthenticatedSession(42L, SESSION_ID, TenantContext.tenant(101L));

    assertThat(session.toString()).isEqualTo("AuthenticatedSession[REDACTED]");
    assertThat(session.toString()).doesNotContain(SESSION_ID.toString(), "42", "101");
  }
}
