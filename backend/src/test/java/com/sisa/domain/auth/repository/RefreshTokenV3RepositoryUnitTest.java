package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenRotationStatus;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

@DisplayName("Refresh Token v3 Repository単体テスト")
class RefreshTokenV3RepositoryUnitTest {

  private static final TenantContext CONTEXT = TenantContext.tenant(Long.MAX_VALUE);

  private static final UUID ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final String HASH = "a".repeat(64);
  private static final String OTHER_HASH = "b".repeat(64);
  private static final Instant START = Instant.parse("2026-12-13T07:00:00.123Z");
  private static final Instant END = START.plusSeconds(60);
  private static final List<String> KEYS =
      List.of(RefreshTokenV3Codec.tokenKey(HASH), RefreshTokenV3Codec.familyKey(ID));

  private StringRedisTemplate redis;
  private ValueOperations<String, String> values;
  private RefreshTokenV3Repository repository;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    redis = mock(StringRedisTemplate.class);
    values = mock(ValueOperations.class);
    repository = new RefreshTokenV3Repository(redis);
  }

  @ParameterizedTest
  @EnumSource(RefreshTokenInitialSaveStatus.class)
  @DisplayName("発行Lua Scriptの結果を正しく分類する")
  void mapsIssueResult(RefreshTokenInitialSaveStatus status) {
    RefreshTokenRecord token = token(RefreshTokenState.ACTIVE);
    RefreshTokenV3FamilyMetadata family = family(RefreshTokenFamilyStatus.ACTIVE, HASH);
    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(KEYS),
            eq(RefreshTokenV3Codec.encodeToken(token)),
            eq(RefreshTokenV3Codec.encodeFamily(family)),
            eq(Long.toString(END.toEpochMilli()))))
        .thenReturn(status.name());
    assertThat(repository.saveInitial(family, token)).isEqualTo(status);
  }

  @Test
  @DisplayName("使用済みTokenを初回発行しない")
  void rejectsUsedInitialToken() {
    assertThatThrownBy(
            () ->
                repository.saveInitial(
                    family(RefreshTokenFamilyStatus.ACTIVE, HASH), token(RefreshTokenState.USED)))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(redis);
  }

  @Test
  @DisplayName("異なるFamily IDで初回発行しない")
  void rejectsMismatchedFamily() {
    RefreshTokenRecord other =
        new RefreshTokenRecord(UUID.randomUUID(), RefreshTokenState.ACTIVE, START, END);
    assertThatThrownBy(
            () -> repository.saveInitial(family(RefreshTokenFamilyStatus.ACTIVE, HASH), other))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(redis);
  }

  @Test
  @DisplayName("不正なHashではRedisにアクセスしない")
  void rejectsHashBeforeRedis() {
    assertThatThrownBy(() -> repository.findActive("invalid", START))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(redis);
  }

  @Test
  @DisplayName("存在しないTokenは空の結果を返す")
  void returnsEmptyForMissingToken() {
    when(redis.opsForValue()).thenReturn(values);
    assertThat(repository.findActive(HASH, START)).isEmpty();
  }

  @Test
  @DisplayName("原子的Snapshotから有効なTokenを取得する")
  void findsActiveToken() {
    stubSnapshot(
        token(RefreshTokenState.ACTIVE),
        family(RefreshTokenFamilyStatus.ACTIVE, HASH),
        END.toEpochMilli(),
        END.toEpochMilli());
    assertThat(repository.findActive(HASH, START))
        .contains(new VerifiedRefreshTokenV3(1L, ID, START, END, CONTEXT));
  }

  @Test
  @DisplayName("予備取得後に消滅したTokenを拒否する")
  void rejectsDisappearedToken() {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0)))
        .thenReturn(RefreshTokenV3Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
    when(redis.execute(ArgumentMatchers.<RedisScript<String>>any(), eq(KEYS)))
        .thenReturn("MISSING");
    assertThat(repository.findActive(HASH, START)).isEmpty();
  }

  @Test
  @DisplayName("使用済みTokenを有効と判定しない")
  void rejectsUsedToken() {
    stubSnapshot(
        token(RefreshTokenState.USED),
        family(RefreshTokenFamilyStatus.ACTIVE, OTHER_HASH),
        END.toEpochMilli(),
        END.toEpochMilli());
    assertThat(repository.findActive(HASH, START)).isEmpty();
  }

  @Test
  @DisplayName("失効済みFamilyを拒否する")
  void rejectsRevokedFamily() {
    stubSnapshot(
        token(RefreshTokenState.ACTIVE),
        family(RefreshTokenFamilyStatus.REVOKED, HASH),
        END.toEpochMilli(),
        END.toEpochMilli());
    assertThat(repository.findActive(HASH, START)).isEmpty();
  }

  @Test
  @DisplayName("有効期限と同じ時刻ではTokenを拒否する")
  void rejectsExpiredToken() {
    stubSnapshot(
        token(RefreshTokenState.ACTIVE),
        family(RefreshTokenFamilyStatus.ACTIVE, HASH),
        END.toEpochMilli(),
        END.toEpochMilli());
    assertThat(repository.findActive(HASH, END)).isEmpty();
  }

  @Test
  @DisplayName("Familyの現在Hashと一致しないACTIVE Tokenを拒否する")
  void rejectsOrphanActiveToken() {
    stubSnapshot(
        token(RefreshTokenState.ACTIVE),
        family(RefreshTokenFamilyStatus.ACTIVE, OTHER_HASH),
        END.toEpochMilli(),
        END.toEpochMilli());
    assertThatThrownBy(() -> repository.findActive(HASH, START))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @Test
  @DisplayName("Redisの絶対有効期限が不一致の場合は拒否する")
  void rejectsExpirationMismatch() {
    stubSnapshot(
        token(RefreshTokenState.ACTIVE),
        family(RefreshTokenFamilyStatus.ACTIVE, HASH),
        END.toEpochMilli() + 1,
        END.toEpochMilli());
    assertThatThrownBy(() -> repository.findActive(HASH, START))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @Test
  @DisplayName("Redis通信障害を正常結果へ変換しない")
  void propagatesRedisFailure() {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0))).thenThrow(new QueryTimeoutException("Simulated timeout."));
    assertThatThrownBy(() -> repository.findActive(HASH, START))
        .isInstanceOf(QueryTimeoutException.class);
  }

  @Test
  @DisplayName("不明なLua Script結果を拒否する")
  void rejectsUnknownResult() {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0)))
        .thenReturn(RefreshTokenV3Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
    when(redis.execute(ArgumentMatchers.<RedisScript<String>>any(), eq(KEYS)))
        .thenReturn("UNKNOWN");
    assertThatThrownBy(() -> repository.findActive(HASH, START))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @ParameterizedTest
  @EnumSource(
      value = RefreshTokenRotationStatus.class,
      names = "ROTATED",
      mode = EnumSource.Mode.EXCLUDE)
  @DisplayName("Rotationの失敗結果にはToken情報を含めない")
  void mapsRotationFailure(RefreshTokenRotationStatus status) {
    stubRotation(status.name());
    assertThat(repository.rotate(HASH, OTHER_HASH, START))
        .isEqualTo(new RefreshTokenV3RotationResult(status, java.util.Optional.empty()));
  }

  @Test
  @DisplayName("正常なRotation結果から検証済みToken情報を取得する")
  void mapsRotationSuccess() {
    String snapshot =
        String.join(
            "\n",
            "ROTATED",
            RefreshTokenV3Codec.encodeToken(token(RefreshTokenState.ACTIVE)),
            RefreshTokenV3Codec.encodeFamily(family(RefreshTokenFamilyStatus.ACTIVE, OTHER_HASH)));
    stubRotation(snapshot);
    assertThat(repository.rotate(HASH, OTHER_HASH, START).token())
        .contains(new VerifiedRefreshTokenV3(1L, ID, START, END, CONTEXT));
  }

  @ParameterizedTest
  @org.junit.jupiter.params.provider.NullAndEmptySource
  @org.junit.jupiter.params.provider.ValueSource(
      strings = {"ROTATED", "UNKNOWN", "ROTATED\ninvalid\ninvalid"})
  @DisplayName("不正なRotation結果を拒否する")
  void rejectsInvalidRotationResult(String result) {
    stubRotation(result);
    assertThatThrownBy(() -> repository.rotate(HASH, OTHER_HASH, START))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  @Test
  @DisplayName("Rotation結果の現在Hashが不一致の場合は拒否する")
  void rejectsWrongRotationHash() {
    stubRotation(
        String.join(
            "\n",
            "ROTATED",
            RefreshTokenV3Codec.encodeToken(token(RefreshTokenState.ACTIVE)),
            RefreshTokenV3Codec.encodeFamily(family(RefreshTokenFamilyStatus.ACTIVE, HASH))));
    assertThatThrownBy(() -> repository.rotate(HASH, OTHER_HASH, START))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("不正な新規HashではRedisにアクセスしない")
  void rejectsInvalidCandidate() {
    assertThatThrownBy(() -> repository.rotate(HASH, "invalid", START))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(redis);
  }

  @Test
  @DisplayName("存在しないTokenではRotation Scriptを実行しない")
  void skipsRotationForMissingToken() {
    when(redis.opsForValue()).thenReturn(values);
    assertThat(repository.rotate(HASH, OTHER_HASH, START).status())
        .isEqualTo(RefreshTokenRotationStatus.INVALID);
    org.mockito.Mockito.verify(redis, org.mockito.Mockito.never())
        .execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            ArgumentMatchers.<List<String>>any(),
            ArgumentMatchers.<String>any());
  }

  @Test
  @DisplayName("Rotation Scriptの通信障害を再試行しない")
  void doesNotRetryRotationTimeout() {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0)))
        .thenReturn(RefreshTokenV3Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
    List<String> keys = List.of(KEYS.get(0), KEYS.get(1), RefreshTokenV3Codec.tokenKey(OTHER_HASH));
    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(keys),
            eq(Long.toString(START.toEpochMilli()))))
        .thenThrow(new QueryTimeoutException("Simulated timeout."));
    assertThatThrownBy(() -> repository.rotate(HASH, OTHER_HASH, START))
        .isInstanceOf(QueryTimeoutException.class);
    org.mockito.Mockito.verify(redis)
        .execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(keys),
            eq(Long.toString(START.toEpochMilli())));
  }

  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(
      strings = {"REVOKED_NOW", "REVOKED", "INVALID", "EXPIRED"})
  @DisplayName("Family失効結果を正しく分類する")
  void mapsRevocationResult(String result) {
    stubRevoke(result);
    assertThat(repository.revokeFamily(HASH, START)).isEqualTo("REVOKED_NOW".equals(result));
  }

  @ParameterizedTest
  @org.junit.jupiter.params.provider.NullAndEmptySource
  @org.junit.jupiter.params.provider.ValueSource(strings = {"UNKNOWN"})
  @DisplayName("不明なFamily失効結果を拒否する")
  void rejectsInvalidRevocationResult(String result) {
    stubRevoke(result);
    assertThatThrownBy(() -> repository.revokeFamily(HASH, START))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("現在時刻が不正な場合はRedisにアクセスしない")
  void rejectsInvalidOperationTime() {
    assertThatThrownBy(() -> repository.rotate(HASH, OTHER_HASH, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> repository.revokeFamily(HASH, Instant.EPOCH.minusMillis(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> repository.rotate(HASH, OTHER_HASH, Instant.MAX))
        .isInstanceOf(IllegalArgumentException.class);
    verifyNoInteractions(redis);
  }

  @Test
  @DisplayName("成功結果と失敗結果のToken有無を検証する")
  void validatesRotationResultInvariant() {
    assertThatThrownBy(
            () ->
                new RefreshTokenV3RotationResult(
                    RefreshTokenRotationStatus.ROTATED, java.util.Optional.empty()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new RefreshTokenV3RotationResult(
                    RefreshTokenRotationStatus.INVALID,
                    java.util.Optional.of(new VerifiedRefreshTokenV3(1L, ID, START, END, CONTEXT))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RefreshTokenV3RotationResult(null, java.util.Optional.empty()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new RefreshTokenV3RotationResult(RefreshTokenRotationStatus.INVALID, null))
        .isInstanceOf(NullPointerException.class);
  }

  private void stubRotation(String result) {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0)))
        .thenReturn(RefreshTokenV3Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(List.of(KEYS.get(0), KEYS.get(1), RefreshTokenV3Codec.tokenKey(OTHER_HASH))),
            eq(Long.toString(START.toEpochMilli()))))
        .thenReturn(result);
  }

  private void stubRevoke(String result) {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0)))
        .thenReturn(RefreshTokenV3Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(KEYS),
            eq(Long.toString(START.toEpochMilli()))))
        .thenReturn(result);
  }

  private void stubSnapshot(
      RefreshTokenRecord token,
      RefreshTokenV3FamilyMetadata family,
      long tokenExpiry,
      long familyExpiry) {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0)))
        .thenReturn(RefreshTokenV3Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
    String snapshot =
        String.join(
            "\n",
            "FOUND",
            RefreshTokenV3Codec.encodeToken(token),
            RefreshTokenV3Codec.encodeFamily(family),
            Long.toString(tokenExpiry),
            Long.toString(familyExpiry));
    when(redis.execute(ArgumentMatchers.<RedisScript<String>>any(), eq(KEYS))).thenReturn(snapshot);
  }

  private static RefreshTokenRecord token(RefreshTokenState state) {
    return new RefreshTokenRecord(ID, state, START, END);
  }

  private static RefreshTokenV3FamilyMetadata family(RefreshTokenFamilyStatus status, String hash) {
    return new RefreshTokenV3FamilyMetadata(1L, ID, status, hash, START, END, CONTEXT);
  }

  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("不正な会員IDを持つ検証結果を拒否する")
  void rejectsInvalidVerifiedUserId(long userId) {

    assertThatThrownBy(() -> new VerifiedRefreshTokenV3(userId, ID, START, END, CONTEXT))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Family IDの欠落を拒否する")
  void rejectsMissingVerifiedFamilyId() {

    assertThatThrownBy(() -> new VerifiedRefreshTokenV3(1L, null, START, END, CONTEXT))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("認証コンテキストの欠落を拒否する")
  void rejectsMissingVerifiedContext() {

    assertThatThrownBy(() -> new VerifiedRefreshTokenV3(1L, ID, START, END, null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("不正な有効期間を持つ検証結果を拒否する")
  void rejectsInvalidVerifiedLifetime() {

    assertThatThrownBy(() -> new VerifiedRefreshTokenV3(1L, ID, START, START, CONTEXT))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("検証結果の文字列表現に識別情報を含めない")
  void redactsVerifiedToken() {

    VerifiedRefreshTokenV3 token = new VerifiedRefreshTokenV3(123456789L, ID, START, END, CONTEXT);

    assertThat(token.toString())
        .isEqualTo("VerifiedRefreshTokenV3[REDACTED]")
        .doesNotContain("123456789", ID.toString(), Long.toString(Long.MAX_VALUE));
  }
}
