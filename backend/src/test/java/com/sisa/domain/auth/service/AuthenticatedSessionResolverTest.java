package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

@DisplayName("認証済みセッション取得テスト")
class AuthenticatedSessionResolverTest {

  private static final UUID SID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final AuthenticatedUser ACCOUNT = principal(TenantContext.account());
  private static final AuthenticatedSession ACCOUNT_SESSION =
      new AuthenticatedSession(42L, SID, TenantContext.account());

  private final AuthenticatedSessionResolver resolver = new AuthenticatedSessionResolver();

  @Test
  @DisplayName("ACCOUNTの検証済みセッションを取得する")
  void resolvesAccount() {
    assertThat(resolver.resolve(authentication(ACCOUNT, ACCOUNT_SESSION)))
        .isSameAs(ACCOUNT_SESSION);
  }

  @Test
  @DisplayName("TENANTの検証済みセッションを取得する")
  void resolvesTenant() {
    TenantContext context = TenantContext.tenant(Long.MAX_VALUE);
    AuthenticatedSession session = new AuthenticatedSession(42L, SID, context);
    assertThat(resolver.resolve(authentication(principal(context), session))).isSameAs(session);
  }

  @Test
  @DisplayName("認証情報がない場合は拒否する")
  void rejectsMissingAuthentication() {
    assertRejected(null);
  }

  @Test
  @DisplayName("未認証Tokenを拒否する")
  void rejectsUnauthenticatedToken() {
    var token = UsernamePasswordAuthenticationToken.unauthenticated(ACCOUNT, null);
    token.setDetails(ACCOUNT_SESSION);
    assertRejected(token);
  }

  @Test
  @DisplayName("想定外の認証Token型を拒否する")
  void rejectsOtherAuthenticationType() {
    var token = new TestingAuthenticationToken(ACCOUNT, null, "ROLE_TEST");
    token.setDetails(ACCOUNT_SESSION);
    assertRejected(token);
  }

  @Test
  @DisplayName("想定外のPrincipal型を拒否する")
  void rejectsInvalidPrincipal() {
    assertRejected(authentication("invalid-principal", ACCOUNT_SESSION));
  }

  @Test
  @DisplayName("セッション情報の欠落を拒否する")
  void rejectsMissingDetails() {
    assertRejected(authentication(ACCOUNT, null));
  }

  @Test
  @DisplayName("想定外のDetails型を拒否する")
  void rejectsInvalidDetails() {
    assertRejected(authentication(ACCOUNT, SID.toString()));
  }

  @Test
  @DisplayName("Principalとセッションの会員ID不一致を拒否する")
  void rejectsDifferentUser() {
    assertRejected(
        authentication(ACCOUNT, new AuthenticatedSession(43L, SID, TenantContext.account())));
  }

  @Test
  @DisplayName("Principalとセッションの会社コンテキスト不一致を拒否する")
  void rejectsDifferentContext() {
    assertRejected(
        authentication(ACCOUNT, new AuthenticatedSession(42L, SID, TenantContext.tenant(101L))));
  }

  private static AuthenticatedUser principal(TenantContext context) {
    return new AuthenticatedUser(
        42L, "user@example.com", "Sample User", UserStatus.ACTIVE, context);
  }

  private static UsernamePasswordAuthenticationToken authentication(
      Object principal, Object details) {
    var token = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
    token.setDetails(details);
    return token;
  }

  private void assertRejected(Authentication authentication) {
    assertThatThrownBy(() -> resolver.resolve(authentication))
        .isInstanceOf(BadCredentialsException.class)
        .hasMessage("Invalid authenticated session.");
  }
}
