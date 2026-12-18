package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

@DisplayName("会社コンテキスト変更Repository契約テスト")
class TenantContextChangeRepositoryTest {

  private static final String OLD = "a".repeat(64);
  private static final String NEXT = "b".repeat(64);
  private static final String OTHER = "c".repeat(64);
  private static final UUID SID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final UUID OTHER_SID = UUID.fromString("550e8400-e29b-41d4-a716-446655440001");
  private static final long USER = Long.MAX_VALUE;
  private static final Instant START = Instant.parse("2026-12-17T09:00:00Z");
  private static final Instant NOW = START.plusSeconds(1);
  private static final Instant END = START.plusSeconds(60);
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext A = TenantContext.tenant(101L);
  private static final TenantContext B = TenantContext.tenant(Long.MAX_VALUE);
  private static final AuthenticatedSession SESSION = new AuthenticatedSession(USER, SID, ACCOUNT);

  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
  private final RefreshTokenV3Repository repository = new RefreshTokenV3Repository(redis);

  static Stream<Arguments> contexts() {
    return Stream.of(Arguments.of(ACCOUNT, A), Arguments.of(A, B), Arguments.of(B, ACCOUNT));
  }

  @ParameterizedTest
  @MethodSource("contexts")
  @DisplayName("検証済みsidとContextをLuaに渡し更新結果を返す")
  void changesContext(TenantContext expected, TenantContext target) {
    AuthenticatedSession session = new AuthenticatedSession(USER, SID, expected);
    stub(NEXT, session, target, snapshot(token(), family(target)));
    assertThat(repository.changeTenantContext(OLD, NEXT, NOW.plusNanos(999999), session, target))
        .isEqualTo(
            new TenantContextChangeResult(
                TenantContextChangeStatus.ROTATED,
                Optional.of(new VerifiedRefreshTokenV3(USER, SID, NOW, END, target))));
    verify(redis)
        .execute(
            ArgumentMatchers.<RedisScript<String>>argThat(
                script -> script.getScriptAsString().contains("Context-change contract:")),
            eq(keys(NEXT)),
            eq(Long.toString(NOW.toEpochMilli())),
            eq(Long.toString(USER)),
            eq(expected.scope().name()),
            eq(tenant(expected)),
            eq(target.scope().name()),
            eq(tenant(target)));
    verifyNoMoreInteractions(redis);
  }

  @ParameterizedTest
  @EnumSource(
      value = TenantContextChangeStatus.class,
      names = "ROTATED",
      mode = EnumSource.Mode.EXCLUDE)
  @DisplayName("Luaの拒否状態はTokenなしで返す")
  void mapsFailures(TenantContextChangeStatus status) {
    stub(NEXT, SESSION, A, status.name());
    assertThat(change()).isEqualTo(new TenantContextChangeResult(status, Optional.empty()));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {"", "UNKNOWN", "ROTATED\nx", "NO\nx\ny", "ROTATED\nx\ny\nz", "ROTATED\nx\ny"})
  @DisplayName("不正なLua応答を拒否する")
  void rejectsMalformedResponse(String response) {
    stub(NEXT, SESSION, A, response);
    assertThatThrownBy(this::change).isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("上限を超えるLua応答を拒否する")
  void rejectsOversizedResponse() {
    stub(NEXT, SESSION, A, "x".repeat(1025));
    assertThatThrownBy(this::change).isInstanceOf(IllegalStateException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "token-family",
        "family-id",
        "user",
        "used",
        "revoked",
        "future",
        "expired",
        "hash",
        "issued",
        "expiry",
        "context"
      })
  @DisplayName("成功応答でもセッション・状態・時刻・Contextの不整合を拒否する")
  void rejectsInconsistentSnapshot(String kind) {
    RefreshTokenRecord token = token();
    RefreshTokenV3FamilyMetadata family = family(A);
    switch (kind) {
      case "token-family" ->
          token = new RefreshTokenRecord(OTHER_SID, RefreshTokenState.ACTIVE, NOW, END);
      case "family-id" ->
          family =
              new RefreshTokenV3FamilyMetadata(
                  USER, OTHER_SID, RefreshTokenFamilyStatus.ACTIVE, NEXT, START, END, A);
      case "user" ->
          family =
              new RefreshTokenV3FamilyMetadata(
                  1L, SID, RefreshTokenFamilyStatus.ACTIVE, NEXT, START, END, A);
      case "used" -> token = new RefreshTokenRecord(SID, RefreshTokenState.USED, NOW, END);
      case "revoked" ->
          family =
              new RefreshTokenV3FamilyMetadata(
                  USER, SID, RefreshTokenFamilyStatus.REVOKED, NEXT, START, END, A);
      case "future" ->
          family =
              new RefreshTokenV3FamilyMetadata(
                  USER, SID, RefreshTokenFamilyStatus.ACTIVE, NEXT, NOW.plusSeconds(1), END, A);
      case "expired" ->
          family =
              new RefreshTokenV3FamilyMetadata(
                  USER, SID, RefreshTokenFamilyStatus.ACTIVE, NEXT, START, NOW, A);
      case "hash" ->
          family =
              new RefreshTokenV3FamilyMetadata(
                  USER, SID, RefreshTokenFamilyStatus.ACTIVE, OTHER, START, END, A);
      case "issued" ->
          token = new RefreshTokenRecord(SID, RefreshTokenState.ACTIVE, NOW.minusMillis(1), END);
      case "expiry" ->
          token = new RefreshTokenRecord(SID, RefreshTokenState.ACTIVE, NOW, END.plusSeconds(1));
      case "context" -> family = family(B);
      default -> throw new AssertionError("Unknown case");
    }
    stub(NEXT, SESSION, A, snapshot(token, family));
    assertThatThrownBy(this::change).isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("同じHashの成功応答は拒否する")
  void rejectsSameHashSuccess() {
    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            USER, SID, RefreshTokenFamilyStatus.ACTIVE, OLD, START, END, A);
    stub(OLD, SESSION, A, snapshot(token(), family));
    assertThatThrownBy(() -> repository.changeTenantContext(OLD, OLD, NOW, SESSION, A))
        .isInstanceOf(IllegalStateException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "session",
        "target",
        "old-hash",
        "new-hash",
        "null-time",
        "negative-time",
        "large-time"
      })
  @DisplayName("不正なJava引数ではRedisへアクセスしない")
  void rejectsInvalidArguments(String kind) {
    AuthenticatedSession session = kind.equals("session") ? null : SESSION;
    TenantContext target = kind.equals("target") ? null : A;
    String oldHash = kind.equals("old-hash") ? "invalid" : OLD;
    String newHash = kind.equals("new-hash") ? "invalid" : NEXT;
    Instant now =
        switch (kind) {
          case "null-time" -> null;
          case "negative-time" -> Instant.EPOCH.minusMillis(1);
          case "large-time" -> Instant.ofEpochMilli(253402300800000L);
          default -> NOW;
        };
    assertThatThrownBy(() -> repository.changeTenantContext(oldHash, newHash, now, session, target))
        .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
    verifyNoInteractions(redis);
  }

  @Test
  @DisplayName("Redis通信例外を隠さず再試行しない")
  void propagatesRedisFailure() {
    QueryTimeoutException failure = new QueryTimeoutException("timeout");
    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(keys(NEXT)),
            eq(Long.toString(NOW.toEpochMilli())),
            eq(Long.toString(USER)),
            eq("ACCOUNT"),
            eq("-"),
            eq("TENANT"),
            eq("101")))
        .thenThrow(failure);
    assertThatThrownBy(this::change).isSameAs(failure);
    verify(redis)
        .execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(keys(NEXT)),
            eq(Long.toString(NOW.toEpochMilli())),
            eq(Long.toString(USER)),
            eq("ACCOUNT"),
            eq("-"),
            eq("TENANT"),
            eq("101"));
    verifyNoMoreInteractions(redis);
  }

  @Test
  @DisplayName("結果のstatusがnullの場合は拒否する")
  void rejectsNullStatus() {
    assertThatThrownBy(() -> new TenantContextChangeResult(null, Optional.empty()))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("結果のOptionalがnullの場合は拒否する")
  void rejectsNullOptional() {
    assertThatThrownBy(() -> new TenantContextChangeResult(TenantContextChangeStatus.INVALID, null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("成功状態にTokenがない場合は拒否する")
  void rejectsSuccessWithoutToken() {
    assertThatThrownBy(
            () ->
                new TenantContextChangeResult(TenantContextChangeStatus.ROTATED, Optional.empty()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("失敗状態にTokenがある場合は拒否する")
  void rejectsFailureWithToken() {
    assertThatThrownBy(
            () ->
                new TenantContextChangeResult(
                    TenantContextChangeStatus.INVALID,
                    Optional.of(new VerifiedRefreshTokenV3(USER, SID, NOW, END, A))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private TenantContextChangeResult change() {
    return repository.changeTenantContext(OLD, NEXT, NOW, SESSION, A);
  }

  private void stub(
      String newHash, AuthenticatedSession session, TenantContext target, String response) {
    TenantContext expected = session.tenantContext();
    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(keys(newHash)),
            eq(Long.toString(NOW.toEpochMilli())),
            eq(session.userId().toString()),
            eq(expected.scope().name()),
            eq(tenant(expected)),
            eq(target.scope().name()),
            eq(tenant(target))))
        .thenReturn(response);
  }

  private static List<String> keys(String newHash) {
    return List.of(
        RefreshTokenV3Codec.tokenKey(OLD),
        RefreshTokenV3Codec.familyKey(SID),
        RefreshTokenV3Codec.tokenKey(newHash));
  }

  private static String tenant(TenantContext context) {
    return context.tenantId() == null ? "-" : context.tenantId().toString();
  }

  private static RefreshTokenRecord token() {
    return new RefreshTokenRecord(SID, RefreshTokenState.ACTIVE, NOW, END);
  }

  private static RefreshTokenV3FamilyMetadata family(TenantContext context) {
    return new RefreshTokenV3FamilyMetadata(
        USER, SID, RefreshTokenFamilyStatus.ACTIVE, NEXT, START, END, context);
  }

  private static String snapshot(RefreshTokenRecord token, RefreshTokenV3FamilyMetadata family) {
    return String.join(
        "\n",
        "ROTATED",
        RefreshTokenV3Codec.encodeToken(token),
        RefreshTokenV3Codec.encodeFamily(family));
  }
}
