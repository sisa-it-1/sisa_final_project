package com.sisa.domain.auth.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

@DisplayName("会社コンテキスト変更エラー契約テスト")
class TenantContextErrorCodeTest {

  @Test
  @DisplayName("認証コンテキスト競合は409として扱う")
  void definesContextConflict() {
    var error = AuthErrorCode.TENANT_CONTEXT_CONFLICT;
    assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(error.getCode()).isEqualTo("AUTH_TENANT_CONTEXT_CONFLICT");
    assertThat(error.getMessage()).isEqualTo("Authentication context has changed.");
  }

  @Test
  @DisplayName("会社コンテキスト変更の内部障害は500として扱う")
  void definesOperationFailure() {
    var error = AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED;
    assertThat(error.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    assertThat(error.getCode()).isEqualTo("AUTH_TENANT_CONTEXT_OPERATION_FAILED");
    assertThat(error.getMessage()).isEqualTo("Tenant context operation failed.");
  }
}
