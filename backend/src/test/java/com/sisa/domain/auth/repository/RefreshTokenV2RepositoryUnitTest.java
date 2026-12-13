package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.token.RefreshTokenFamilyMetadata;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.VerifiedRefreshToken;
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

@DisplayName("Refresh Token v2 Repository単体テスト")
class RefreshTokenV2RepositoryUnitTest {

  private static final UUID ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final String HASH = "a".repeat(64);
  private static final String OTHER_HASH = "b".repeat(64);
  private static final Instant START = Instant.parse("2026-12-13T07:00:00.123Z");
  private static final Instant END = START.plusSeconds(60);
  private static final List<String> KEYS =
      List.of(RefreshTokenV2Codec.tokenKey(HASH), RefreshTokenV2Codec.familyKey(ID));

  private StringRedisTemplate redis;
  private ValueOperations<String, String> values;
  private RefreshTokenV2Repository repository;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    redis = mock(StringRedisTemplate.class);
    values = mock(ValueOperations.class);
    repository = new RefreshTokenV2Repository(redis);
  }

  @ParameterizedTest
  @EnumSource(RefreshTokenInitialSaveStatus.class)
  @DisplayName("発行Lua Scriptの結果を正しく分類する")
  void mapsIssueResult(RefreshTokenInitialSaveStatus status) {
    RefreshTokenRecord token = token(RefreshTokenState.ACTIVE);
    RefreshTokenFamilyMetadata family = family(RefreshTokenFamilyStatus.ACTIVE, HASH);
    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(KEYS),
            eq(RefreshTokenV2Codec.encodeToken(token)),
            eq(RefreshTokenV2Codec.encodeFamily(family)),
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
        .contains(new VerifiedRefreshToken(1L, ID, START, END));
  }

  @Test
  @DisplayName("予備取得後に消滅したTokenを拒否する")
  void rejectsDisappearedToken() {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0)))
        .thenReturn(RefreshTokenV2Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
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
        .thenReturn(RefreshTokenV2Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
    when(redis.execute(ArgumentMatchers.<RedisScript<String>>any(), eq(KEYS)))
        .thenReturn("UNKNOWN");
    assertThatThrownBy(() -> repository.findActive(HASH, START))
        .isInstanceOf(IllegalStateException.class)
        .hasNoCause();
  }

  private void stubSnapshot(
      RefreshTokenRecord token,
      RefreshTokenFamilyMetadata family,
      long tokenExpiry,
      long familyExpiry) {
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(KEYS.get(0)))
        .thenReturn(RefreshTokenV2Codec.encodeToken(token(RefreshTokenState.ACTIVE)));
    String snapshot =
        String.join(
            "\n",
            "FOUND",
            RefreshTokenV2Codec.encodeToken(token),
            RefreshTokenV2Codec.encodeFamily(family),
            Long.toString(tokenExpiry),
            Long.toString(familyExpiry));
    when(redis.execute(ArgumentMatchers.<RedisScript<String>>any(), eq(KEYS))).thenReturn(snapshot);
  }

  private static RefreshTokenRecord token(RefreshTokenState state) {
    return new RefreshTokenRecord(ID, state, START, END);
  }

  private static RefreshTokenFamilyMetadata family(RefreshTokenFamilyStatus status, String hash) {
    return new RefreshTokenFamilyMetadata(1L, ID, status, hash, START, END);
  }
}
