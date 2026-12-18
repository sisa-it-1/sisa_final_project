package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.service.RefreshTokenService;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.TenantContext;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("会社コンテキスト変更サービス実Redis統合テスト")
class TenantContextServiceRedisIntegrationTest {
  private static final Long USER = Long.MAX_VALUE;
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext A = TenantContext.tenant(101L);
  private static final TenantContext B = TenantContext.tenant(Long.MAX_VALUE);
  private static final RefreshTokenHasher HASHER = new RefreshTokenHasher();
  private static GenericContainer<?> redis;
  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate template;
  private static RefreshTokenService service;
  private static DefaultRedisScript<Long> expiration;

  @BeforeAll
  static void startRedis() {
    redis =
        new GenericContainer<>(DockerImageName.parse("redis:8.4.9-alpine"))
            .withExposedPorts(6379)
            .waitingFor(Wait.forListeningPort())
            .withStartupTimeout(Duration.ofSeconds(60));
    redis.start();
    connectionFactory = new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(6379));
    connectionFactory.afterPropertiesSet();
    template = new StringRedisTemplate(connectionFactory);
    service =
        new RefreshTokenService(
            new RefreshTokenProperties(Duration.ofMinutes(5)),
            new RefreshTokenGenerator(new SecureRandom()),
            HASHER,
            new RefreshTokenV3Repository(template),
            Clock.systemUTC());
    expiration = new DefaultRedisScript<>();
    expiration.setScriptText("return redis.call('PEXPIRETIME', KEYS[1])");
    expiration.setResultType(Long.class);
  }

  @AfterAll
  static void stopRedis() {
    try {
      if (connectionFactory != null) {
        connectionFactory.destroy();
      }
    } finally {
      if (redis != null) {
        redis.stop();
      }
    }
  }

  @Test
  @DisplayName("会社選択・切替・解除後の通常RefreshでContextと絶対TTLを維持する")
  void preservesContextThroughRefresh() {
    IssuedRefreshToken initial = service.issueRefreshToken(USER);
    IssuedRefreshToken selected = change(initial, ACCOUNT, A).refreshToken();
    assertRotation(initial, selected, A);
    IssuedRefreshToken refreshed = refresh(selected, A);
    IssuedRefreshToken switched = change(refreshed, A, B).refreshToken();
    assertRotation(refreshed, switched, B);
    IssuedRefreshToken refreshedAgain = refresh(switched, B);
    IssuedRefreshToken cleared = change(refreshedAgain, B, ACCOUNT).refreshToken();
    assertRotation(refreshedAgain, cleared, ACCOUNT);
    IssuedRefreshToken last = refresh(cleared, ACCOUNT);
    assertThat(last.familyId()).isEqualTo(initial.familyId());
    assertThat(last.expiresAt()).isEqualTo(initial.expiresAt());
    assertThat(family(last).createdAt()).isEqualTo(initial.issuedAt());
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("同一Contextの要求でもRotationする")
  void rotatesSameContext(boolean tenant) {
    IssuedRefreshToken token = service.issueRefreshToken(USER);
    TenantContext context = tenant ? A : ACCOUNT;
    if (tenant) {
      token = change(token, ACCOUNT, A).refreshToken();
    }
    IssuedRefreshToken next = change(token, context, context).refreshToken();
    assertRotation(token, next, context);
  }

  @Test
  @DisplayName("古いJWT Contextと新しいACTIVE Cookieの組み合わせは409とする")
  void rejectsStaleContextWithoutMutation() {
    IssuedRefreshToken initial = service.issueRefreshToken(USER);
    IssuedRefreshToken current = change(initial, ACCOUNT, A).refreshToken();
    var before = snapshot(current);
    assertFailure(() -> change(current, ACCOUNT, B), AuthErrorCode.TENANT_CONTEXT_CONFLICT);
    assertThat(snapshot(current)).isEqualTo(before);
    assertThat(service.verifyRefreshToken(current.tokenValue()).tenantContext()).isEqualTo(A);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("別FamilyのACTIVE Cookieは会員が同一でも異なっても変更しない")
  void rejectsForeignActiveCookie(boolean sameUser) {
    IssuedRefreshToken own = service.issueRefreshToken(USER);
    IssuedRefreshToken foreign = service.issueRefreshToken(sameUser ? USER : 42L);
    var ownBefore = snapshot(own);
    var foreignBefore = snapshot(foreign);
    assertFailure(
        () -> service.changeTenantContext(foreign.tokenValue(), session(own, ACCOUNT), A),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
    assertThat(snapshot(own)).isEqualTo(ownBefore);
    assertThat(snapshot(foreign)).isEqualTo(foreignBefore);
    assertThat(service.verifyRefreshToken(foreign.tokenValue()).familyId())
        .isEqualTo(foreign.familyId());
  }

  @Test
  @DisplayName("別FamilyのUSED Cookieで他のFamilyを失効させない")
  void rejectsForeignUsedCookie() {
    IssuedRefreshToken own = service.issueRefreshToken(USER);
    IssuedRefreshToken foreign = service.issueRefreshToken(USER);
    IssuedRefreshToken foreignNext = change(foreign, ACCOUNT, A).refreshToken();
    var ownBefore = snapshot(own);
    var foreignBefore = snapshot(foreignNext);
    var usedBefore = snapshot(foreign);
    assertFailure(
        () -> service.changeTenantContext(foreign.tokenValue(), session(own, ACCOUNT), B),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
    assertThat(snapshot(own)).isEqualTo(ownBefore);
    assertThat(snapshot(foreignNext)).isEqualTo(foreignBefore);
    assertThat(snapshot(foreign)).isEqualTo(usedBefore);
    assertThat(service.verifyRefreshToken(foreignNext.tokenValue()).tenantContext()).isEqualTo(A);
  }

  @Test
  @DisplayName("同一FamilyのUSED Token再利用は当該Familyだけを失効する")
  void revokesOnlyReusedFamily() {
    IssuedRefreshToken initial = service.issueRefreshToken(USER);
    IssuedRefreshToken other = service.issueRefreshToken(USER);
    IssuedRefreshToken current = change(initial, ACCOUNT, A).refreshToken();
    var otherBefore = snapshot(other);
    assertFailure(() -> change(initial, ACCOUNT, B), AuthErrorCode.REFRESH_TOKEN_INVALID);
    assertRevoked(current);
    assertThat(snapshot(other)).isEqualTo(otherBefore);
    assertThat(service.verifyRefreshToken(other.tokenValue()).tenantContext()).isEqualTo(ACCOUNT);
  }

  @Test
  @DisplayName("通常RefreshでもContext変更前のUSED Token再利用を検出する")
  void normalRefreshDetectsReuse() {
    IssuedRefreshToken initial = service.issueRefreshToken(USER);
    IssuedRefreshToken current = change(initial, ACCOUNT, A).refreshToken();
    assertFailure(
        () -> service.rotateRefreshToken(initial.tokenValue()),
        AuthErrorCode.REFRESH_TOKEN_INVALID);
    assertRevoked(current);
  }

  @Test
  @DisplayName("FamilyのTTL不整合ではFail Closedとし書き換えない")
  void rejectsCorruptedTtl() {
    IssuedRefreshToken initial = service.issueRefreshToken(USER);
    assertThat(template.expire(familyKey(initial), Duration.ofSeconds(30))).isTrue();
    var before = snapshot(initial);
    assertFailure(() -> change(initial, ACCOUNT, A), AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    assertThat(snapshot(initial)).isEqualTo(before);
  }

  @Test
  @DisplayName("異なる会社への同時切替では一方のみRotationし再利用でFamilyを失効する")
  void racesTwoChanges() throws Exception {
    IssuedRefreshToken initial = service.issueRefreshToken(USER);
    IssuedRefreshToken selected = change(initial, ACCOUNT, A).refreshToken();
    var outcomes = race(() -> change(selected, A, B), () -> change(selected, A, ACCOUNT));
    assertRotationRace(selected, outcomes);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("会社選択または解除と通常Refreshの競合でFamily整合性を維持する")
  void racesRefresh(boolean clear) throws Exception {
    IssuedRefreshToken initial = service.issueRefreshToken(USER);
    IssuedRefreshToken token = clear ? change(initial, ACCOUNT, A).refreshToken() : initial;
    TenantContext expected = clear ? A : ACCOUNT;
    TenantContext target = clear ? ACCOUNT : A;
    var outcomes =
        race(
            () -> change(token, expected, target),
            () -> service.rotateRefreshToken(token.tokenValue()));
    assertRotationRace(token, outcomes);
  }

  @Test
  @DisplayName("会社切替とLogoutの競合後はFamilyが必ず失効している")
  void racesLogout() throws Exception {
    IssuedRefreshToken initial = service.issueRefreshToken(USER);
    IssuedRefreshToken selected = change(initial, ACCOUNT, A).refreshToken();
    var outcomes =
        race(
            () -> change(selected, A, B),
            () -> {
              assertThat(service.revokeRefreshToken(selected.tokenValue())).isTrue();
              return null;
            });
    Outcome changed = outcomes.get(0);
    assertThat(outcomes.get(1).error()).isNull();
    assertThat(family(selected).status()).isEqualTo(RefreshTokenFamilyStatus.REVOKED);
    assertThat(expiry(familyKey(selected))).isEqualTo(selected.expiresAt().toEpochMilli());
    if (changed.token() != null) {
      assertThat(changed.error()).isNull();
      assertRevoked(changed.token().refreshToken());
    } else {
      assertThat(changed.error()).isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID);
      assertRevoked(selected);
    }
  }

  private static AuthenticatedSession session(IssuedRefreshToken token, TenantContext context) {
    return new AuthenticatedSession(USER, token.familyId(), context);
  }

  private static RotatedRefreshToken change(
      IssuedRefreshToken token, TenantContext from, TenantContext to) {
    return service.changeTenantContext(token.tokenValue(), session(token, from), to);
  }

  private static IssuedRefreshToken refresh(IssuedRefreshToken previous, TenantContext context) {
    RotatedRefreshToken rotated = service.rotateRefreshToken(previous.tokenValue());
    assertThat(rotated.userId()).isEqualTo(USER.longValue());
    assertThat(rotated.tenantContext()).isEqualTo(context);
    assertRotation(previous, rotated.refreshToken(), context);
    return rotated.refreshToken();
  }

  private static void assertRotation(
      IssuedRefreshToken before, IssuedRefreshToken after, TenantContext context) {
    assertThat(after.tokenValue()).isNotEqualTo(before.tokenValue());
    assertThat(after.familyId()).isEqualTo(before.familyId());
    assertThat(after.expiresAt()).isEqualTo(before.expiresAt());
    assertThat(family(after).tenantContext()).isEqualTo(context);
    assertThat(family(after).status()).isEqualTo(RefreshTokenFamilyStatus.ACTIVE);
    assertThat(family(after).currentTokenHash()).isEqualTo(HASHER.hash(after.tokenValue()));
    assertThat(RefreshTokenV3Codec.decodeToken(value(tokenKey(before))).state())
        .isEqualTo(RefreshTokenState.USED);
    assertThat(RefreshTokenV3Codec.decodeToken(value(tokenKey(after))).state())
        .isEqualTo(RefreshTokenState.ACTIVE);
    assertThat(service.verifyRefreshToken(after.tokenValue()).tenantContext()).isEqualTo(context);
    for (String key : List.of(tokenKey(before), tokenKey(after), familyKey(after))) {
      assertThat(expiry(key)).isEqualTo(before.expiresAt().toEpochMilli());
    }
  }

  private static void assertRotationRace(IssuedRefreshToken before, List<Outcome> outcomes) {
    var winners = outcomes.stream().filter(o -> o.token() != null).toList();
    var losers = outcomes.stream().filter(o -> o.error() != null).toList();
    assertThat(winners).hasSize(1);
    assertThat(losers).hasSize(1);
    assertThat(losers.getFirst().error()).isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID);
    RotatedRefreshToken winner = winners.getFirst().token();
    IssuedRefreshToken next = winner.refreshToken();
    assertThat(next.familyId()).isEqualTo(before.familyId());
    assertThat(next.expiresAt()).isEqualTo(before.expiresAt());
    assertThat(family(next).currentTokenHash()).isEqualTo(HASHER.hash(next.tokenValue()));
    assertThat(family(next).tenantContext()).isEqualTo(winner.tenantContext());
    assertThat(RefreshTokenV3Codec.decodeToken(value(tokenKey(before))).state())
        .isEqualTo(RefreshTokenState.USED);
    assertThat(expiry(tokenKey(next))).isEqualTo(before.expiresAt().toEpochMilli());
    assertRevoked(next);
  }

  private static List<Outcome> race(
      Supplier<RotatedRefreshToken> first, Supplier<RotatedRefreshToken> second) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      var left = pool.submit(() -> runTogether(first, ready, start));
      var right = pool.submit(() -> runTogether(second, ready, start));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      return List.of(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS));
    } finally {
      start.countDown();
      pool.shutdownNow();
      assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
  }

  private static Outcome runTogether(
      Supplier<RotatedRefreshToken> action, CountDownLatch ready, CountDownLatch start)
      throws InterruptedException {
    ready.countDown();
    if (!start.await(10, TimeUnit.SECONDS)) {
      throw new IllegalStateException("Race start timeout.");
    }
    try {
      return new Outcome(action.get(), null);
    } catch (BusinessException error) {
      return new Outcome(null, error.getErrorCode());
    }
  }

  private record Outcome(RotatedRefreshToken token, ErrorCode error) {}

  private static void assertRevoked(IssuedRefreshToken token) {
    assertThat(family(token).status()).isEqualTo(RefreshTokenFamilyStatus.REVOKED);
    assertThat(expiry(familyKey(token))).isEqualTo(token.expiresAt().toEpochMilli());
    assertFailure(
        () -> service.verifyRefreshToken(token.tokenValue()), AuthErrorCode.REFRESH_TOKEN_INVALID);
  }

  private static void assertFailure(Supplier<?> action, AuthErrorCode code) {
    assertThatThrownBy(action::get)
        .isInstanceOfSatisfying(
            BusinessException.class, error -> assertThat(error.getErrorCode()).isEqualTo(code));
  }

  private static List<Object> snapshot(IssuedRefreshToken token) {
    return List.of(
        value(tokenKey(token)),
        value(familyKey(token)),
        expiry(tokenKey(token)),
        expiry(familyKey(token)));
  }

  private static RefreshTokenV3FamilyMetadata family(IssuedRefreshToken token) {
    return RefreshTokenV3Codec.decodeFamily(value(familyKey(token)));
  }

  private static String value(String key) {
    return template.opsForValue().get(key);
  }

  private static Long expiry(String key) {
    return template.execute(expiration, List.of(key));
  }

  private static String tokenKey(IssuedRefreshToken token) {
    return RefreshTokenV3Codec.tokenKey(HASHER.hash(token.tokenValue()));
  }

  private static String familyKey(IssuedRefreshToken token) {
    return RefreshTokenV3Codec.familyKey(token.familyId());
  }
}
