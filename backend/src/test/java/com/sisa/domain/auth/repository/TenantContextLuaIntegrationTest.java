package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.global.security.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@DisplayName("会社コンテキスト変更Luaの実Redis統合テスト")
class TenantContextLuaIntegrationTest {

  private static final String OLD_HASH = "a".repeat(64);
  private static final String NEW_HASH = "b".repeat(64);
  private static final String THIRD_HASH = "c".repeat(64);
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext A = TenantContext.tenant(101L);
  private static final TenantContext B = TenantContext.tenant(Long.MAX_VALUE);
  private static GenericContainer<?> redis;
  private static LettuceConnectionFactory connectionFactory;
  private static StringRedisTemplate template;
  private static RefreshTokenV3Repository repository;
  private static DefaultRedisScript<String> change;
  private static DefaultRedisScript<Long> expiration;
  private final List<String> cleanup = new ArrayList<>();
  private UUID sid;
  private Instant start;
  private Instant end;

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
    repository = new RefreshTokenV3Repository(template);
    change = new DefaultRedisScript<>();
    change.setLocation(new ClassPathResource("redis/change-tenant-context-v3.lua"));
    change.setResultType(String.class);
    expiration = new DefaultRedisScript<>();
    expiration.setScriptText("return redis.call('PEXPIRETIME', KEYS[1])");
    expiration.setResultType(Long.class);
  }

  @BeforeEach
  void setUp() {
    sid = UUID.randomUUID();
    start = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    end = start.plusSeconds(60);
    cleanup.addAll(List.of(key(OLD_HASH), key(NEW_HASH), key(THIRD_HASH), familyKey(sid)));
  }

  @AfterEach
  void cleanUp() {
    template.delete(cleanup);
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
  @DisplayName("ACCOUNTからTENANTへ変更して絶対TTLを維持する")
  void selectsTenant() {
    assertTransition(ACCOUNT, A);
  }

  @Test
  @DisplayName("TENANT間を切り替える")
  void switchesTenant() {
    assertTransition(A, B);
  }

  @Test
  @DisplayName("TENANTからACCOUNTに戻る")
  void clearsTenant() {
    assertTransition(B, ACCOUNT);
  }

  @Test
  @DisplayName("同じ会社の再選択でもRotationする")
  void reselectsTenant() {
    assertTransition(A, A);
  }

  @Test
  @DisplayName("ACCOUNTの再解除でもRotationする")
  void clearsAccount() {
    assertTransition(ACCOUNT, ACCOUNT);
  }

  @Test
  @DisplayName("最大Long会員IDを精度損失なく検証する")
  void retainsMaximumUserId() {
    issue(Long.MAX_VALUE, ACCOUNT, sid, OLD_HASH);
    assertThat(execute(OLD_HASH, sid, NEW_HASH, Long.MAX_VALUE, ACCOUNT, B, start))
        .startsWith("ROTATED\n");
    assertThat(repository.findActive(NEW_HASH, start).orElseThrow().userId())
        .isEqualTo(Long.MAX_VALUE);
  }

  @Test
  @DisplayName("別FamilyのACTIVE Cookieを拒否し変更しない")
  void rejectsForeignActiveCookie() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    UUID other = UUID.randomUUID();
    issue(42L, ACCOUNT, other, THIRD_HASH);
    String otherBefore = value(familyKey(other));
    assertUnchanged("INVALID", () -> execute(OLD_HASH, other, NEW_HASH, 42L, ACCOUNT, A, start));
    assertThat(value(familyKey(other))).isEqualTo(otherBefore);
    assertThat(repository.findActive(THIRD_HASH, start)).isPresent();
  }

  @Test
  @DisplayName("別会員のCookieを拒否し変更しない")
  void rejectsWrongUser() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    assertUnchanged("INVALID", () -> execute(OLD_HASH, sid, NEW_HASH, 43L, ACCOUNT, A, start));
  }

  @Test
  @DisplayName("ACTIVE CookieとJWTのContext不一致は変更しない")
  void rejectsContextConflict() {
    issue(42L, A, sid, OLD_HASH);
    assertUnchanged(
        "CONTEXT_CONFLICT", () -> execute(OLD_HASH, sid, NEW_HASH, 42L, B, ACCOUNT, start));
  }

  @Test
  @DisplayName("候補Hash衝突時は既存状態を変更しない")
  void rejectsCollision() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    template.opsForValue().set(key(NEW_HASH), "occupied", Duration.ofSeconds(60));
    assertUnchanged(
        "TOKEN_COLLISION", () -> execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, start));
  }

  @Test
  @DisplayName("同一FamilyのUSED Token再利用でFamilyを失効する")
  void revokesOnReuseAfterContextChange() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    assertThat(execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, start)).startsWith("ROTATED\n");
    assertThat(execute(OLD_HASH, sid, THIRD_HASH, 42L, ACCOUNT, B, start))
        .isEqualTo("REUSE_DETECTED");
    assertThat(repository.findActive(NEW_HASH, start)).isEmpty();
    assertThat(RefreshTokenV3Codec.decodeFamily(value(familyKey(sid))).status())
        .isEqualTo(RefreshTokenFamilyStatus.REVOKED);
    assertThat(template.execute(expiration, List.of(familyKey(sid)))).isEqualTo(end.toEpochMilli());
    assertThat(template.hasKey(key(THIRD_HASH))).isFalse();
  }

  @Test
  @DisplayName("別FamilyのUSED Cookieでは失効させない")
  void rejectsForeignUsedCookie() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    assertThat(execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, start)).startsWith("ROTATED\n");
    UUID other = UUID.randomUUID();
    issue(42L, ACCOUNT, other, THIRD_HASH);
    String before = value(familyKey(sid));
    String otherBefore = value(familyKey(other));
    assertThat(execute(OLD_HASH, other, THIRD_HASH, 42L, ACCOUNT, B, start)).isEqualTo("INVALID");
    assertThat(value(familyKey(sid))).isEqualTo(before);
    assertThat(value(familyKey(other))).isEqualTo(otherBefore);
    assertThat(repository.findActive(NEW_HASH, start)).isPresent();
    assertThat(repository.findActive(THIRD_HASH, start)).isPresent();
  }

  @Test
  @DisplayName("同じFamily IDでも会員不一致ならUSED Tokenで失効させない")
  void rejectsWrongUserWithUsedCookie() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    assertThat(execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, start)).startsWith("ROTATED\n");
    String before = value(familyKey(sid));
    assertThat(execute(OLD_HASH, sid, THIRD_HASH, 43L, ACCOUNT, B, start)).isEqualTo("INVALID");
    assertThat(value(familyKey(sid))).isEqualTo(before);
    assertThat(repository.findActive(NEW_HASH, start)).isPresent();
    assertThat(template.hasKey(key(THIRD_HASH))).isFalse();
  }

  @Test
  @DisplayName("絶対有効期限に達した要求を拒否する")
  void rejectsExpired() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    assertUnchanged("EXPIRED", () -> execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, end));
  }

  @Test
  @DisplayName("失効済みFamilyを拒否する")
  void rejectsRevoked() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    assertThat(repository.revokeFamily(OLD_HASH, start)).isTrue();
    assertUnchanged("REVOKED", () -> execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, start));
  }

  @Test
  @DisplayName("存在しないTokenを拒否する")
  void rejectsMissingToken() {
    assertUnchanged("INVALID", () -> execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, start));
  }

  @Test
  @DisplayName("不正な更新先Contextを変更前に拒否する")
  void rejectsInvalidTarget() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    assertErrorUnchanged(
        () ->
            template.execute(
                change,
                List.of(key(OLD_HASH), familyKey(sid), key(NEW_HASH)),
                Long.toString(start.toEpochMilli()),
                "42",
                "ACCOUNT",
                "-",
                "TENANT",
                "01"));
  }

  @Test
  @DisplayName("TokenのTTL欠落時は変更しない")
  void rejectsMissingTtl() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    template.persist(key(OLD_HASH));
    assertErrorUnchanged(() -> execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, start));
  }

  @Test
  @DisplayName("Familyの絶対TTL不一致時は変更しない")
  void rejectsTtlMismatch() {
    issue(42L, ACCOUNT, sid, OLD_HASH);
    template.expire(familyKey(sid), Duration.ofSeconds(30));
    assertErrorUnchanged(() -> execute(OLD_HASH, sid, NEW_HASH, 42L, ACCOUNT, A, start));
  }

  private void assertTransition(TenantContext before, TenantContext after) {
    issue(42L, before, sid, OLD_HASH);
    String reply = execute(OLD_HASH, sid, NEW_HASH, 42L, before, after, start);
    assertThat(reply).startsWith("ROTATED\n");
    var family = RefreshTokenV3Codec.decodeFamily(value(familyKey(sid)));
    assertThat(family.userId()).isEqualTo(42L);
    assertThat(family.familyId()).isEqualTo(sid);
    assertThat(family.tenantContext()).isEqualTo(after);
    assertThat(family.status()).isEqualTo(RefreshTokenFamilyStatus.ACTIVE);
    assertThat(family.currentTokenHash()).isEqualTo(NEW_HASH);
    assertThat(family.createdAt()).isEqualTo(start);
    assertThat(family.expiresAt()).isEqualTo(end);
    assertThat(RefreshTokenV3Codec.decodeToken(value(key(OLD_HASH))).state())
        .isEqualTo(RefreshTokenState.USED);
    assertThat(RefreshTokenV3Codec.decodeToken(value(key(NEW_HASH))).state())
        .isEqualTo(RefreshTokenState.ACTIVE);
    assertThat(repository.findActive(OLD_HASH, start)).isEmpty();
    assertThat(repository.findActive(NEW_HASH, start).orElseThrow().tenantContext())
        .isEqualTo(after);
    for (String k : List.of(key(OLD_HASH), key(NEW_HASH), familyKey(sid))) {
      assertThat(template.execute(expiration, List.of(k))).isEqualTo(end.toEpochMilli());
    }
  }

  private void issue(long user, TenantContext context, UUID id, String hash) {
    if (!cleanup.contains(familyKey(id))) {
      cleanup.add(familyKey(id));
    }
    assertThat(
            repository.saveInitial(
                new RefreshTokenV3FamilyMetadata(
                    user, id, RefreshTokenFamilyStatus.ACTIVE, hash, start, end, context),
                new RefreshTokenRecord(id, RefreshTokenState.ACTIVE, start, end)))
        .isEqualTo(RefreshTokenInitialSaveStatus.SAVED);
  }

  private String execute(
      String oldHash,
      UUID id,
      String newHash,
      long user,
      TenantContext expected,
      TenantContext target,
      Instant now) {
    return template.execute(
        change,
        List.of(key(oldHash), familyKey(id), key(newHash)),
        Long.toString(now.toEpochMilli()),
        Long.toString(user),
        expected.scope().name(),
        tenant(expected),
        target.scope().name(),
        tenant(target));
  }

  private static String tenant(TenantContext context) {
    return context.tenantId() == null ? "-" : context.tenantId().toString();
  }

  private List<Object> snapshot() {
    List<Object> values = new ArrayList<>();
    for (String k : List.of(key(OLD_HASH), familyKey(sid), key(NEW_HASH))) {
      values.add(value(k));
      values.add(template.execute(expiration, List.of(k)));
    }
    return values;
  }

  private void assertUnchanged(String expected, java.util.function.Supplier<String> action) {
    var before = snapshot();
    assertThat(action.get()).isEqualTo(expected);
    assertThat(snapshot()).isEqualTo(before);
  }

  private void assertErrorUnchanged(java.util.function.Supplier<String> action) {
    var before = snapshot();
    assertThatThrownBy(action::get).isInstanceOf(DataAccessException.class);
    assertThat(snapshot()).isEqualTo(before);
  }

  private static String value(String key) {
    return template.opsForValue().get(key);
  }

  private static String key(String hash) {
    return RefreshTokenV3Codec.tokenKey(hash);
  }

  private static String familyKey(UUID id) {
    return RefreshTokenV3Codec.familyKey(id);
  }
}
