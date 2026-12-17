package com.sisa.domain.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.global.security.AuthScope;
import com.sisa.global.security.TenantContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;

@DisplayName("Access Token認証コンテキストの単体テスト")
class AccessTokenContextTest {

  private static final UUID SESSION_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  @Test
  @DisplayName("ACCOUNT ScopeのClaimを生成および復元できる")
  void roundTripsAccountContext() {

    AccessTokenContext context = new AccessTokenContext(TenantContext.account(), SESSION_ID);

    Map<String, Object> claims = context.writeTo(JwtClaimsSet.builder()).build().getClaims();

    assertThat(claims)
        .containsEntry("scope", "ACCOUNT")
        .containsEntry("sid", SESSION_ID.toString())
        .doesNotContainKey("tenant_id");

    assertThat(AccessTokenContext.fromClaims(claims)).isEqualTo(context);
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("TENANT Scopeの会社IDを文字列として生成および復元する")
  void roundTripsTenantContext(long tenantId) {

    AccessTokenContext context = new AccessTokenContext(TenantContext.tenant(tenantId), SESSION_ID);

    Map<String, Object> claims = context.writeTo(JwtClaimsSet.builder()).build().getClaims();

    assertThat(claims)
        .containsEntry("scope", "TENANT")
        .containsEntry("tenant_id", Long.toString(tenantId))
        .containsEntry("sid", SESSION_ID.toString());

    AccessTokenContext restored = AccessTokenContext.fromClaims(claims);

    assertThat(restored).isEqualTo(context);

    assertThat(restored.tenantContext().scope()).isEqualTo(AuthScope.TENANT);

    assertThat(restored.tenantContext().tenantId()).isEqualTo(tenantId);
  }

  @Test
  @DisplayName("ACCOUNT Scopeの書き込み時に古い会社IDを除去する")
  void removesStaleTenantId() {

    JwtClaimsSet.Builder builder =
        JwtClaimsSet.builder()
            .subject("42")
            .claim("scope", "TENANT")
            .claim("tenant_id", "101")
            .claim("sid", UUID.randomUUID().toString());

    AccessTokenContext context = new AccessTokenContext(TenantContext.account(), SESSION_ID);

    Map<String, Object> claims = context.writeTo(builder).build().getClaims();

    assertThat(claims)
        .containsEntry("sub", "42")
        .containsEntry("scope", "ACCOUNT")
        .containsEntry("sid", SESSION_ID.toString())
        .doesNotContainKey("tenant_id");
  }

  @Test
  @DisplayName("Tenant Contextの欠落を拒否する")
  void rejectsMissingContext() {

    assertThatThrownBy(() -> new AccessTokenContext(null, SESSION_ID))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Session IDの欠落を拒否する")
  void rejectsMissingSessionId() {

    assertThatThrownBy(() -> new AccessTokenContext(TenantContext.account(), null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Claim Mapの欠落を拒否する")
  void rejectsNullClaims() {

    assertInvalid(null);
  }

  @Test
  @DisplayName("文字列表現に会社IDとSession IDを含めない")
  void redactsContextInformation() {

    AccessTokenContext context =
        new AccessTokenContext(TenantContext.tenant(987654321L), SESSION_ID);

    assertThat(context.toString())
        .isEqualTo("AccessTokenContext[REDACTED]")
        .doesNotContain("987654321", SESSION_ID.toString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"scope", "sid", "tenant_id"})
  @DisplayName("必須の認証コンテキストClaimが欠落した場合は拒否する")
  void rejectsMissingRequiredClaim(String claimName) {

    Map<String, Object> claims = tenantClaims();

    claims.remove(claimName);

    assertInvalid(claims);
  }

  @ParameterizedTest
  @MethodSource("invalidScopes")
  @DisplayName("不正なScope Claimを拒否する")
  void rejectsInvalidScope(Object scope) {

    Map<String, Object> claims = accountClaims();

    claims.put("scope", scope);

    assertInvalid(claims);
  }

  static Stream<Arguments> invalidScopes() {

    return Stream.of((Object) null, "", " ", "account", "UNKNOWN", 1L, List.of("ACCOUNT"), true)
        .map(value -> Arguments.of(value));
  }

  @ParameterizedTest
  @MethodSource("invalidSessionIds")
  @DisplayName("不正なSession ID Claimを拒否する")
  void rejectsInvalidSessionId(Object sessionId) {

    Map<String, Object> claims = accountClaims();

    claims.put("sid", sessionId);

    assertInvalid(claims);
  }

  static Stream<Arguments> invalidSessionIds() {

    return Stream.of(
            (Object) null,
            "",
            " ",
            "invalid-uuid",
            "1-1-1-1-1",
            "550E8400-E29B-41D4-A716-446655440000",
            "g50e8400-e29b-41d4-a716-446655440000",
            1L,
            true,
            List.of("550e8400-e29b-41d4-a716-446655440000"))
        .map(value -> Arguments.of(value));
  }

  @ParameterizedTest
  @MethodSource("accountTenantIds")
  @DisplayName("ACCOUNT Scopeへの会社IDの混入を拒否する")
  void rejectsTenantIdInAccountContext(Object tenantId) {

    Map<String, Object> claims = accountClaims();

    claims.put("tenant_id", tenantId);

    assertInvalid(claims);
  }

  static Stream<Arguments> accountTenantIds() {

    return Stream.of((Object) null, "1", 1L, "", List.of("1")).map(value -> Arguments.of(value));
  }

  @ParameterizedTest
  @MethodSource("invalidTenantIds")
  @DisplayName("不正な会社ID Claimを拒否する")
  void rejectsInvalidTenantId(Object tenantId) {

    Map<String, Object> claims = tenantClaims();

    claims.put("tenant_id", tenantId);

    assertInvalid(claims);
  }

  static Stream<Arguments> invalidTenantIds() {

    return Stream.of(
            (Object) null,
            "",
            " ",
            "0",
            "-1",
            "01",
            "+1",
            "1.0",
            "1e3",
            " 1",
            "1 ",
            "9223372036854775808",
            "１",
            1L,
            true,
            List.of("1"))
        .map(value -> Arguments.of(value));
  }

  private static Map<String, Object> accountClaims() {

    return new HashMap<>(Map.of("scope", "ACCOUNT", "sid", SESSION_ID.toString()));
  }

  private static Map<String, Object> tenantClaims() {

    return new HashMap<>(
        Map.of(
            "scope", "TENANT",
            "tenant_id", "101",
            "sid", SESSION_ID.toString()));
  }

  private static void assertInvalid(Map<String, ?> claims) {

    assertThatThrownBy(() -> AccessTokenContext.fromClaims(claims))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid access token context.")
        .hasNoCause();
  }
}
