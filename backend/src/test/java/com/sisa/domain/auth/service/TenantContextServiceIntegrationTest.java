package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenCookieFactory;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DisplayName("会社コンテキスト変更Service・MySQL・Redis統合テスト")
class TenantContextServiceIntegrationTest {

  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final String TOKEN_PREFIX = "auth:refresh-token:v3:";
  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";
  private static final DefaultRedisScript<Long> EXPIRATION =
      new DefaultRedisScript<>("return redis.call('PEXPIRETIME', KEYS[1])", Long.class);

  private final Set<String> emails = new HashSet<>();
  private final Set<Long> tenants = new HashSet<>();
  private final Set<UUID> families = new HashSet<>();

  @Autowired private TenantContextService service;
  @Autowired private RefreshService refreshService;
  @Autowired private RefreshTokenService refreshTokens;
  @Autowired private RefreshTokenV3Repository refreshRepository;
  @Autowired private RefreshTokenHasher hasher;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;
  @Autowired private PlatformTransactionManager transactionManager;
  @MockitoSpyBean private JwtTokenProvider jwt;
  @MockitoSpyBean private RefreshTokenCookieFactory cookieFactory;

  @AfterEach
  void cleanUp() {
    try {
      // このテストが発行したFamilyに属するTokenだけを削除する。
      Set<String> keys = redis.keys(TOKEN_PREFIX + "*");
      if (keys != null) {
        for (String key : keys) {
          String value = redis.opsForValue().get(key);
          if (value != null && families.stream().anyMatch(id -> value.startsWith(id + "|"))) {
            redis.delete(key);
          }
        }
      }
      for (UUID family : families) {
        redis.delete(familyKey(family));
      }
    } finally {
      for (Long tenant : tenants) {
        jdbc.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenant);
        jdbc.update("DELETE FROM tenants WHERE id = ?", tenant);
      }
      for (String email : emails) {
        jdbc.update("DELETE FROM users WHERE email = ?", email);
      }
    }
  }

  @Test
  @DisplayName("会社選択・切替・解除と通常Refreshで署名済みContextを維持する")
  void changesContextAndRefreshes() {
    Long user = createUser();
    Long first = createTenant();
    Long second = createTenant();
    membership(user, first);
    membership(user, second);
    Session initial = issue(user);
    Session selected = change(initial, TenantContext.tenant(first));
    Session switched = change(selected, TenantContext.tenant(second));
    Session refreshed =
        assertResult(
            switched, TenantContext.tenant(second), refreshService.refresh(switched.raw()));
    Session cleared = change(refreshed, ACCOUNT);
    assertResult(cleared, ACCOUNT, refreshService.refresh(cleared.raw()));
  }

  @Test
  @DisplayName("同一Contextの再選択・解除でもTokenを更新する")
  void rotatesSameContext() {
    Long user = createUser();
    Long tenant = createTenant();
    membership(user, tenant);
    Session initial = issue(user);
    Session account = change(initial, ACCOUNT);
    Session selected = change(account, TenantContext.tenant(tenant));
    change(selected, TenantContext.tenant(tenant));
  }

  @Test
  @DisplayName("未所属の会社を選択できず既存Tokenを維持する")
  void deniesMissingMembership() {
    Long user = createUser();
    Long tenant = createTenant();
    Session initial = issue(user);
    assertFailure(
        () ->
            service.changeTenantContext(
                initial.raw(), session(initial), TenantContext.tenant(tenant)),
        OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    assertActive(initial);
  }

  @Test
  @DisplayName("所属解除後もACCOUNTへ復帰できる")
  void clearsAfterMembershipEnds() {
    Long user = createUser();
    Long tenant = createTenant();
    membership(user, tenant);
    Session selected = change(issue(user), TenantContext.tenant(tenant));
    assertThat(
            jdbc.update(
                "UPDATE tenant_memberships SET status = 'INACTIVE', ended_at = CURRENT_TIMESTAMP(6), updated_at = CURRENT_TIMESTAMP(6) WHERE tenant_id = ? AND user_id = ?",
                tenant,
                user))
        .isEqualTo(1);
    assertFailure(
        () ->
            service.changeTenantContext(
                selected.raw(), session(selected), TenantContext.tenant(tenant)),
        OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    assertActive(selected);
    Session cleared = change(selected, ACCOUNT);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM tenant_memberships WHERE tenant_id = ? AND user_id = ? AND status = 'INACTIVE'",
                Long.class,
                tenant,
                user))
        .isEqualTo(1L);
    assertActive(cleared);
  }

  @Test
  @DisplayName("無効会社は再選択できないがACCOUNTへ復帰できる")
  void clearsAfterTenantDisabled() {
    Long user = createUser();
    Long tenant = createTenant();
    membership(user, tenant);
    Session selected = change(issue(user), TenantContext.tenant(tenant));
    assertThat(
            jdbc.update(
                "UPDATE tenants SET status = 'INACTIVE', updated_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
                tenant))
        .isEqualTo(1);
    assertFailure(
        () ->
            service.changeTenantContext(
                selected.raw(), session(selected), TenantContext.tenant(tenant)),
        OrganizationErrorCode.NOT_FOUND);
    assertActive(selected);
    change(selected, ACCOUNT);
  }

  @Test
  @DisplayName("停止会員はACCOUNTへの解除もできない")
  void deniesSuspendedUser() {
    Long user = createUser();
    Long tenant = createTenant();
    membership(user, tenant);
    Session selected = change(issue(user), TenantContext.tenant(tenant));
    assertThat(jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", user))
        .isEqualTo(1);
    assertFailure(
        () -> service.changeTenantContext(selected.raw(), session(selected), ACCOUNT),
        AuthErrorCode.ACCESS_TOKEN_INVALID);
    assertActive(selected);
  }

  @Test
  @DisplayName("旧JWTと新CookieのContext競合ではFamilyを変更しない")
  void rejectsStaleContext() {
    Long user = createUser();
    Long tenant = createTenant();
    membership(user, tenant);
    Session initial = issue(user);
    Session selected = change(initial, TenantContext.tenant(tenant));
    assertFailure(
        () -> service.changeTenantContext(selected.raw(), session(initial), ACCOUNT),
        AuthErrorCode.TENANT_CONTEXT_CONFLICT);
    assertActive(selected);
    change(selected, ACCOUNT);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("JWTまたはCookie発行失敗で対象Familyのみ補償失効する")
  void compensatesIssuanceFailure(boolean jwtFailure) {
    Long user = createUser();
    Long tenant = createTenant();
    membership(user, tenant);
    Session initial = issue(user);
    Session independent = issue(user);
    TenantContext target = TenantContext.tenant(tenant);
    AuthenticatedSession authenticated = session(initial);
    if (jwtFailure) {
      doThrow(new IllegalStateException("test JWT failure"))
          .when(jwt)
          .issueAccessToken(eq(user), eq(new AccessTokenContext(target, initial.family())));
    } else {
      doThrow(new IllegalStateException("test cookie failure"))
          .when(cookieFactory)
          .create(any(IssuedRefreshToken.class));
    }
    assertFailure(
        () -> service.changeTenantContext(initial.raw(), authenticated, target),
        AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    String family = redis.opsForValue().get(familyKey(initial.family()));
    assertThat(family).isNotNull();
    String[] fields = family.split("\\|", -1);
    assertThat(fields).hasSize(8);
    assertThat(fields[2]).isEqualTo("REVOKED");
    assertThat(redis.opsForValue().get(TOKEN_PREFIX + fields[3])).contains("|ACTIVE|");
    assertThat(redis.opsForValue().get(tokenKey(initial.raw()))).contains("|USED|");
    assertThat(redis.execute(EXPIRATION, List.of(familyKey(initial.family()))))
        .isEqualTo(initial.expiry().toEpochMilli());
    assertActive(independent);
    assertFailure(
        () -> refreshTokens.verifyRefreshToken(initial.raw()), AuthErrorCode.REFRESH_TOKEN_INVALID);
    assertThat(refreshRepository.findActive(fields[3], Instant.now())).isEmpty();
  }

  @Test
  @DisplayName("既存DB Transaction内では公開Serviceを実行しない")
  void rejectsExistingTransaction() {
    Long user = createUser();
    Long tenant = createTenant();
    membership(user, tenant);
    Session initial = issue(user);
    assertThatThrownBy(
            () ->
                new TransactionTemplate(transactionManager)
                    .executeWithoutResult(
                        status ->
                            service.changeTenantContext(
                                initial.raw(), session(initial), TenantContext.tenant(tenant))))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertActive(initial);
    change(initial, TenantContext.tenant(tenant));
  }

  private Session issue(Long user) {
    var refresh = refreshTokens.issueRefreshToken(user);
    families.add(refresh.familyId());
    var access = jwt.issueAccessToken(user, new AccessTokenContext(ACCOUNT, refresh.familyId()));
    return new Session(
        user,
        refresh.familyId(),
        refresh.expiresAt(),
        access.tokenValue(),
        refresh.tokenValue(),
        ACCOUNT);
  }

  private AuthenticatedSession session(Session tokens) {
    VerifiedAccessToken verified = jwt.verifyAccessToken(tokens.access());
    return new AuthenticatedSession(
        verified.userId(), verified.context().sessionId(), verified.context().tenantContext());
  }

  private Session change(Session previous, TenantContext target) {
    return assertResult(
        previous, target, service.changeTenantContext(previous.raw(), session(previous), target));
  }

  private Session assertResult(Session previous, TenantContext target, RefreshResult result) {
    var response = result.response();
    var cookie = result.refreshTokenCookie();
    var verified = jwt.verifyAccessToken(response.accessToken());
    var oldAccess = jwt.verifyAccessToken(previous.access());
    assertThat(verified.userId()).isEqualTo(previous.user());
    assertThat(verified.context().sessionId()).isEqualTo(previous.family());
    assertThat(verified.context().tenantContext()).isEqualTo(target);
    assertThat(verified.tokenId()).isNotEqualTo(oldAccess.tokenId());
    assertThat(response.user().userId()).isEqualTo(previous.user());
    assertThat(response.tenantContext()).isEqualTo(target);
    assertThat(response.tokenType()).isEqualTo("Bearer");
    assertThat(response.expiresIn()).isPositive().isLessThanOrEqualTo(900L);
    assertThat(cookie.getName()).isEqualTo("refresh_token");
    assertThat(cookie.getPath()).isEqualTo("/api/auth");
    assertThat(cookie.getSameSite()).isEqualTo("Lax");
    assertThat(cookie.isHttpOnly()).isTrue();
    assertThat(cookie.getMaxAge().toSeconds()).isPositive().isLessThanOrEqualTo(604800L);
    assertThat(cookie.getValue()).isNotEqualTo(previous.raw());
    assertThat(redis.opsForValue().get(tokenKey(previous.raw()))).contains("|USED|");
    assertThat(redis.execute(EXPIRATION, List.of(tokenKey(previous.raw()))))
        .isEqualTo(previous.expiry().toEpochMilli());
    Session next =
        new Session(
            previous.user(),
            previous.family(),
            previous.expiry(),
            response.accessToken(),
            cookie.getValue(),
            target);
    assertActive(next);
    return next;
  }

  private void assertActive(Session tokens) {
    var metadata = refreshTokens.verifyRefreshToken(tokens.raw());
    assertThat(metadata.userId()).isEqualTo(tokens.user().longValue());
    assertThat(metadata.familyId()).isEqualTo(tokens.family());
    assertThat(metadata.tenantContext()).isEqualTo(tokens.context());
    assertThat(metadata.expiresAt()).isEqualTo(tokens.expiry());
    assertThat(redis.execute(EXPIRATION, List.of(tokenKey(tokens.raw()))))
        .isEqualTo(tokens.expiry().toEpochMilli());
    assertThat(redis.execute(EXPIRATION, List.of(familyKey(tokens.family()))))
        .isEqualTo(tokens.expiry().toEpochMilli());
  }

  private Long createUser() {
    String email = "context-service-" + UUID.randomUUID() + "@example.com";
    emails.add(email);
    jdbc.update(
        "INSERT INTO users (email, display_name, status, email_verified_at, created_at, updated_at) VALUES (?, ?, 'ACTIVE', ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))",
        email,
        "Context test",
        Timestamp.from(Instant.now()));
    Long id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    assertThat(id).isNotNull().isPositive();
    return id;
  }

  private Long createTenant() {
    String name = "context-service-" + UUID.randomUUID();
    jdbc.update(
        "INSERT INTO tenants (name, status, created_at, updated_at) VALUES (?, 'ACTIVE', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))",
        name);
    Long id = jdbc.queryForObject("SELECT id FROM tenants WHERE name = ?", Long.class, name);
    assertThat(id).isNotNull().isPositive();
    tenants.add(id);
    return id;
  }

  private void membership(Long user, Long tenant) {
    jdbc.update(
        "INSERT INTO tenant_memberships (tenant_id, user_id, role, status, joined_at, ended_at, created_at, updated_at) VALUES (?, ?, 'MEMBER', 'ACTIVE', CURRENT_TIMESTAMP(6), NULL, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))",
        tenant,
        user);
  }

  private String tokenKey(String raw) {
    return TOKEN_PREFIX + hasher.hash(raw);
  }

  private static String familyKey(UUID family) {
    return FAMILY_PREFIX + family;
  }

  private static void assertFailure(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable operation, ErrorCode code) {
    assertThatThrownBy(operation)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
  }

  private record Session(
      Long user, UUID family, Instant expiry, String access, String raw, TenantContext context) {
    @Override
    public String toString() {
      return "Session[REDACTED]";
    }
  }
}
