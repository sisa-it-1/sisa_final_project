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
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

@DisplayName("Refresh Token v2 Repository防御的検証単体テスト")
class RefreshTokenV2RepositoryDefensiveTest {

  private static final long USER_ID = 1L;

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final UUID OTHER_FAMILY_ID =
      UUID.fromString("550e8400-e29b-41d4-a716-446655440001");

  private static final String HASH = "a".repeat(64);

  private static final String NEXT_HASH = "b".repeat(64);

  private static final Instant START = Instant.parse("2026-12-13T07:00:00.123Z");

  private static final Instant END = START.plusSeconds(60);

  private static final Instant ROTATION_TIME = START.plusSeconds(2);

  private static final List<String> LOOKUP_KEYS =
      List.of(RefreshTokenV2Codec.tokenKey(HASH), RefreshTokenV2Codec.familyKey(FAMILY_ID));

  private static final List<String> ROTATION_KEYS =
      List.of(
          RefreshTokenV2Codec.tokenKey(HASH),
          RefreshTokenV2Codec.familyKey(FAMILY_ID),
          RefreshTokenV2Codec.tokenKey(NEXT_HASH));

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
  @EnumSource(InvalidInitialState.class)
  @DisplayName("初回発行時の不整合をRedisアクセス前に拒否する")
  void rejectsInvalidInitialState(InvalidInitialState invalidState) {

    RefreshTokenFamilyMetadata family = activeFamily(HASH);

    RefreshTokenRecord token = activeToken();

    switch (invalidState) {
      case REVOKED_FAMILY ->
          family = family(FAMILY_ID, RefreshTokenFamilyStatus.REVOKED, HASH, START, END);

      case DIFFERENT_ISSUED_AT ->
          token = token(FAMILY_ID, RefreshTokenState.ACTIVE, START.plusMillis(1), END);

      case DIFFERENT_EXPIRATION ->
          token = token(FAMILY_ID, RefreshTokenState.ACTIVE, START, END.minusSeconds(1));
    }

    RefreshTokenFamilyMetadata invalidFamily = family;

    RefreshTokenRecord invalidToken = token;

    assertThatThrownBy(() -> repository.saveInitial(invalidFamily, invalidToken))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Invalid initial refresh token state.");

    verifyNoInteractions(redis);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"UNKNOWN"})
  @DisplayName("不明または欠落した発行結果を成功として扱わない")
  void rejectsInvalidIssueResult(String result) {

    RefreshTokenFamilyMetadata family = activeFamily(HASH);

    RefreshTokenRecord token = activeToken();

    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(LOOKUP_KEYS),
            eq(RefreshTokenV2Codec.encodeToken(token)),
            eq(RefreshTokenV2Codec.encodeFamily(family)),
            eq(Long.toString(END.toEpochMilli()))))
        .thenReturn(result);

    assertThatThrownBy(() -> repository.saveInitial(family, token))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid refresh token v2 operation result.");
  }

  @ParameterizedTest
  @MethodSource("invalidLookupResponses")
  @DisplayName("不正なSnapshot形式ではTokenを認証しない")
  void rejectsMalformedLookupResponse(String result) {

    stubLookup(result);

    assertThatThrownBy(() -> repository.findActive(HASH, START))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid refresh token v2 operation result.");
  }

  @ParameterizedTest
  @EnumSource(InvalidLookupState.class)
  @DisplayName("TokenとFamilyのSnapshot不整合を認証成功として扱わない")
  void rejectsInconsistentLookupState(InvalidLookupState invalidState) {

    RefreshTokenRecord token = activeToken();

    RefreshTokenFamilyMetadata family = activeFamily(HASH);

    long tokenExpiration = END.toEpochMilli();

    long familyExpiration = END.toEpochMilli();

    switch (invalidState) {
      case LOCATED_FAMILY_MISMATCH -> {
        token = token(OTHER_FAMILY_ID, RefreshTokenState.ACTIVE, START, END);

        family = family(OTHER_FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, HASH, START, END);
      }

      case TOKEN_AND_FAMILY_ID_MISMATCH ->
          family = family(OTHER_FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, HASH, START, END);

      case ISSUED_BEFORE_FAMILY_CREATION ->
          family =
              family(FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, HASH, START.plusSeconds(1), END);

      case TOKEN_AND_FAMILY_EXPIRATION_MISMATCH -> {
        token = token(FAMILY_ID, RefreshTokenState.ACTIVE, START, END.minusSeconds(1));

        tokenExpiration = token.expiresAt().toEpochMilli();
      }

      case TOKEN_REDIS_EXPIRATION_MISMATCH -> tokenExpiration = END.toEpochMilli() - 1;

      case FAMILY_REDIS_EXPIRATION_MISMATCH -> familyExpiration = END.toEpochMilli() - 1;

      case USED_CURRENT_TOKEN -> token = token(FAMILY_ID, RefreshTokenState.USED, START, END);
    }

    String snapshot = lookupSnapshot(token, family, tokenExpiration, familyExpiration);

    stubLookup(snapshot);

    assertThatThrownBy(() -> repository.findActive(HASH, START))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid refresh token v2 operation result.");
  }

  @Test
  @DisplayName("有効なFamilyでも未来に発行されたTokenを拒否する")
  void rejectsFutureIssuedTokenInActiveFamily() {

    RefreshTokenRecord token = token(FAMILY_ID, RefreshTokenState.ACTIVE, START.plusMillis(1), END);

    RefreshTokenFamilyMetadata family = activeFamily(HASH);

    stubLookup(lookupSnapshot(token, family, END.toEpochMilli(), END.toEpochMilli()));

    assertThat(repository.findActive(HASH, START)).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(InvalidRotationState.class)
  @DisplayName("Rotation成功応答の不整合を成功として扱わない")
  void rejectsInconsistentRotationResponse(InvalidRotationState invalidState) {

    RefreshTokenRecord located = activeToken();

    RefreshTokenRecord rotated = token(FAMILY_ID, RefreshTokenState.ACTIVE, ROTATION_TIME, END);

    RefreshTokenFamilyMetadata family = activeFamily(NEXT_HASH);

    switch (invalidState) {
      case LOCATED_FAMILY_MISMATCH -> {
        rotated = token(OTHER_FAMILY_ID, RefreshTokenState.ACTIVE, ROTATION_TIME, END);

        family = family(OTHER_FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, NEXT_HASH, START, END);
      }

      case TOKEN_AND_FAMILY_ID_MISMATCH ->
          family = family(OTHER_FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, NEXT_HASH, START, END);

      case ROTATED_TOKEN_IS_USED ->
          rotated = token(FAMILY_ID, RefreshTokenState.USED, ROTATION_TIME, END);

      case REVOKED_FAMILY ->
          family = family(FAMILY_ID, RefreshTokenFamilyStatus.REVOKED, NEXT_HASH, START, END);

      case ISSUED_AT_MISMATCH ->
          rotated = token(FAMILY_ID, RefreshTokenState.ACTIVE, ROTATION_TIME.plusMillis(1), END);

      case ISSUED_BEFORE_LOCATED_TOKEN ->
          located = token(FAMILY_ID, RefreshTokenState.ACTIVE, ROTATION_TIME.plusMillis(1), END);

      case PREVIOUS_EXPIRATION_CHANGED -> {
        rotated = token(FAMILY_ID, RefreshTokenState.ACTIVE, ROTATION_TIME, END.minusSeconds(1));

        family =
            family(
                FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, NEXT_HASH, START, END.minusSeconds(1));
      }

      case FAMILY_EXPIRATION_MISMATCH ->
          family =
              family(
                  FAMILY_ID,
                  RefreshTokenFamilyStatus.ACTIVE,
                  NEXT_HASH,
                  START,
                  END.minusSeconds(1));
    }

    String response =
        String.join(
            "\n",
            "ROTATED",
            RefreshTokenV2Codec.encodeToken(rotated),
            RefreshTokenV2Codec.encodeFamily(family));

    stubRotation(located, response);

    assertThatThrownBy(() -> repository.rotate(HASH, NEXT_HASH, ROTATION_TIME))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid refresh token v2 operation result.");
  }

  private void stubLookup(String response) {

    when(redis.opsForValue()).thenReturn(values);

    when(values.get(LOOKUP_KEYS.getFirst()))
        .thenReturn(RefreshTokenV2Codec.encodeToken(activeToken()));

    when(redis.execute(ArgumentMatchers.<RedisScript<String>>any(), eq(LOOKUP_KEYS)))
        .thenReturn(response);
  }

  private void stubRotation(RefreshTokenRecord located, String response) {

    when(redis.opsForValue()).thenReturn(values);

    when(values.get(ROTATION_KEYS.getFirst())).thenReturn(RefreshTokenV2Codec.encodeToken(located));

    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(ROTATION_KEYS),
            eq(Long.toString(ROTATION_TIME.toEpochMilli()))))
        .thenReturn(response);
  }

  private static String lookupSnapshot(
      RefreshTokenRecord token,
      RefreshTokenFamilyMetadata family,
      long tokenExpiration,
      long familyExpiration) {

    return String.join(
        "\n",
        "FOUND",
        RefreshTokenV2Codec.encodeToken(token),
        RefreshTokenV2Codec.encodeFamily(family),
        Long.toString(tokenExpiration),
        Long.toString(familyExpiration));
  }

  private static RefreshTokenRecord activeToken() {

    return token(FAMILY_ID, RefreshTokenState.ACTIVE, START, END);
  }

  private static RefreshTokenFamilyMetadata activeFamily(String currentHash) {

    return family(FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, currentHash, START, END);
  }

  private static RefreshTokenRecord token(
      UUID familyId, RefreshTokenState state, Instant issuedAt, Instant expiresAt) {

    return new RefreshTokenRecord(familyId, state, issuedAt, expiresAt);
  }

  private static RefreshTokenFamilyMetadata family(
      UUID familyId,
      RefreshTokenFamilyStatus status,
      String currentHash,
      Instant createdAt,
      Instant expiresAt) {

    return new RefreshTokenFamilyMetadata(
        USER_ID, familyId, status, currentHash, createdAt, expiresAt);
  }

  private static Stream<String> invalidLookupResponses() {

    return Stream.of(null, "", "UNKNOWN", "FOUND\nx", "OTHER\nx\ny\n1\n2", "X".repeat(1025));
  }

  private enum InvalidInitialState {
    REVOKED_FAMILY,
    DIFFERENT_ISSUED_AT,
    DIFFERENT_EXPIRATION
  }

  private enum InvalidLookupState {
    LOCATED_FAMILY_MISMATCH,
    TOKEN_AND_FAMILY_ID_MISMATCH,
    ISSUED_BEFORE_FAMILY_CREATION,
    TOKEN_AND_FAMILY_EXPIRATION_MISMATCH,
    TOKEN_REDIS_EXPIRATION_MISMATCH,
    FAMILY_REDIS_EXPIRATION_MISMATCH,
    USED_CURRENT_TOKEN
  }

  private enum InvalidRotationState {
    LOCATED_FAMILY_MISMATCH,
    TOKEN_AND_FAMILY_ID_MISMATCH,
    ROTATED_TOKEN_IS_USED,
    REVOKED_FAMILY,
    ISSUED_AT_MISMATCH,
    ISSUED_BEFORE_LOCATED_TOKEN,
    PREVIOUS_EXPIRATION_CHANGED,
    FAMILY_EXPIRATION_MISMATCH
  }
}
