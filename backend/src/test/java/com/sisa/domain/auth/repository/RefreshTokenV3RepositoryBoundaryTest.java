package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

@DisplayName("Refresh Token v3 Repository境界値・防御分岐テスト")
class RefreshTokenV3RepositoryBoundaryTest {

  private static final TenantContext CONTEXT = TenantContext.tenant(Long.MAX_VALUE);

  private static final long USER_ID = 1L;

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final String HASH = "a".repeat(64);

  private static final String NEXT_HASH = "b".repeat(64);

  private static final Instant START = Instant.parse("2026-12-13T07:00:00.123Z");

  private static final Instant ROTATION_TIME = START.plusSeconds(1);

  private static final Instant END = START.plusSeconds(60);

  private static final String INVALID_RESULT_MESSAGE = "Invalid refresh token v3 operation result.";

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

  @Test
  @DisplayName("最大長を超えるRotation応答を拒否する")
  void rejectsOversizedRotationResponse() {

    String oversizedResponse = "X".repeat(1025);

    stubRotation(NEXT_HASH, oversizedResponse);

    assertRotationRejected(NEXT_HASH);

    verifySingleRotationExecution(NEXT_HASH);
  }

  @Test
  @DisplayName("フィールド数が正しくても不正なRotationヘッダーを拒否する")
  void rejectsWrongRotationHeader() {

    String response = createRotationResponse("UNKNOWN", NEXT_HASH);

    stubRotation(NEXT_HASH, response);

    assertRotationRejected(NEXT_HASH);

    verifySingleRotationExecution(NEXT_HASH);
  }

  @Test
  @DisplayName("旧Hashと新Hashが同一のRotation成功応答を拒否する")
  void rejectsSameHashSuccessResponse() {

    String response = createRotationResponse("ROTATED", HASH);

    stubRotation(HASH, response);

    assertRotationRejected(HASH);

    verifySingleRotationExecution(HASH);
  }

  @Test
  @DisplayName("nullの有効期限表現を拒否する")
  void rejectsNullExpiration() {

    assertThatThrownBy(() -> RefreshTokenV3Codec.decodeExpiration(null))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid refresh token v3 record.")
        .hasNoCause();
  }

  private void stubRotation(String nextHash, String response) {

    RefreshTokenRecord originalToken =
        new RefreshTokenRecord(FAMILY_ID, RefreshTokenState.ACTIVE, START, END);

    when(redis.opsForValue()).thenReturn(values);

    when(values.get(RefreshTokenV3Codec.tokenKey(HASH)))
        .thenReturn(RefreshTokenV3Codec.encodeToken(originalToken));

    when(redis.execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(rotationKeys(nextHash)),
            eq(Long.toString(ROTATION_TIME.toEpochMilli()))))
        .thenReturn(response);
  }

  private static String createRotationResponse(String header, String currentHash) {

    RefreshTokenRecord rotated =
        new RefreshTokenRecord(FAMILY_ID, RefreshTokenState.ACTIVE, ROTATION_TIME, END);

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            USER_ID, FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, currentHash, START, END, CONTEXT);

    return String.join(
        "\n",
        header,
        RefreshTokenV3Codec.encodeToken(rotated),
        RefreshTokenV3Codec.encodeFamily(family));
  }

  private static List<String> rotationKeys(String nextHash) {

    return List.of(
        RefreshTokenV3Codec.tokenKey(HASH),
        RefreshTokenV3Codec.familyKey(FAMILY_ID),
        RefreshTokenV3Codec.tokenKey(nextHash));
  }

  private void assertRotationRejected(String nextHash) {

    assertThatThrownBy(() -> repository.rotate(HASH, nextHash, ROTATION_TIME))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(INVALID_RESULT_MESSAGE)
        .hasNoCause();
  }

  private void verifySingleRotationExecution(String nextHash) {

    verify(redis).opsForValue();

    verify(values).get(RefreshTokenV3Codec.tokenKey(HASH));

    verify(redis)
        .execute(
            ArgumentMatchers.<RedisScript<String>>any(),
            eq(rotationKeys(nextHash)),
            eq(Long.toString(ROTATION_TIME.toEpochMilli())));

    verifyNoMoreInteractions(redis, values);
  }
}
