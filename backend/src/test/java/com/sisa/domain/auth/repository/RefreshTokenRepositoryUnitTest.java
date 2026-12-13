package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.token.RefreshTokenMetadata;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("Refresh Tokenリポジトリ単体テスト")
class RefreshTokenRepositoryUnitTest {

  private static final String TOKEN_HASH = "a".repeat(64);

  private static final String REDIS_KEY = "auth:refresh-token:v1:" + TOKEN_HASH;

  private static final Duration TTL = Duration.ofMinutes(1);

  private static final Instant ISSUED_AT = Instant.parse("2026-12-13T07:00:00Z");

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final RefreshTokenMetadata METADATA =
      new RefreshTokenMetadata(1L, FAMILY_ID, ISSUED_AT, ISSUED_AT.plus(TTL));

  private static final String VALID_JSON =
      """
      {
        "userId": 1,
        "familyId": "550e8400-e29b-41d4-a716-446655440000",
        "issuedAt": "2026-12-13T07:00:00Z",
        "expiresAt": "2026-12-13T07:01:00Z"
      }
      """;

  @Mock private StringRedisTemplate redisTemplate;

  @Mock private ValueOperations<String, String> valueOperations;

  private RefreshTokenRepository repository;

  @BeforeEach
  void setUp() {

    repository = new RefreshTokenRepository(redisTemplate);
  }

  @Test
  @DisplayName("MetadataをJSON形式でTTL付き保存する")
  void savesMetadataWithTtl() {

    when(redisTemplate.opsForValue()).thenReturn(valueOperations);

    when(valueOperations.setIfAbsent(eq(REDIS_KEY), anyString(), eq(TTL))).thenReturn(true);

    assertThat(repository.save(TOKEN_HASH, METADATA)).isTrue();

    ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);

    verify(valueOperations).setIfAbsent(eq(REDIS_KEY), captor.capture(), eq(TTL));

    JsonNode json = JsonMapper.builder().build().readTree(captor.getValue());

    assertThat(json.size()).isEqualTo(4);

    assertThat(json.path("userId").longValue()).isEqualTo(1L);

    assertThat(json.path("familyId").stringValue()).isEqualTo(FAMILY_ID.toString());

    assertThat(json.path("issuedAt").stringValue()).isEqualTo(ISSUED_AT.toString());

    assertThat(json.path("expiresAt").stringValue()).isEqualTo(ISSUED_AT.plus(TTL).toString());
  }

  @Test
  @DisplayName("既存Keyがある場合は保存に失敗する")
  void rejectsDuplicateKey() {

    when(redisTemplate.opsForValue()).thenReturn(valueOperations);

    when(valueOperations.setIfAbsent(eq(REDIS_KEY), anyString(), eq(TTL))).thenReturn(false);

    assertThat(repository.save(TOKEN_HASH, METADATA)).isFalse();
  }

  @Test
  @DisplayName("保存結果がnullの場合は例外を送出する")
  void rejectsNullSaveResult() {

    when(redisTemplate.opsForValue()).thenReturn(valueOperations);

    when(valueOperations.setIfAbsent(eq(REDIS_KEY), anyString(), eq(TTL))).thenReturn(null);

    assertThatThrownBy(() -> repository.save(TOKEN_HASH, METADATA))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Refresh token save returned no result.");
  }

  @Test
  @DisplayName("正常なMetadataを取得する")
  void findsValidMetadata() {

    mockLookupResult("FOUND:" + VALID_JSON);

    assertThat(repository.find(TOKEN_HASH)).contains(METADATA);
  }

  @Test
  @DisplayName("存在しないTokenはOptional.emptyを返す")
  void returnsEmptyForMissingToken() {

    mockLookupResult("MISSING");

    assertThat(repository.find(TOKEN_HASH)).isEmpty();
  }

  @Test
  @DisplayName("取得結果がnullの場合は例外を送出する")
  void rejectsNullLookupResult() {

    mockLookupResult(null);

    assertThatThrownBy(() -> repository.find(TOKEN_HASH))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Refresh token lookup returned no result.");
  }

  @Test
  @DisplayName("想定外のLua Script戻り値を拒否する")
  void rejectsUnexpectedLookupResult() {

    mockLookupResult("UNEXPECTED");

    assertThatThrownBy(() -> repository.find(TOKEN_HASH))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Unexpected refresh token lookup result.");
  }

  @ParameterizedTest
  @MethodSource("invalidJsonValues")
  @DisplayName("不正なMetadataを拒否する")
  void rejectsInvalidMetadata(String json) {

    mockLookupResult("FOUND:" + json);

    assertThatThrownBy(() -> repository.find(TOKEN_HASH))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid refresh token metadata.")
        .hasNoCause();
  }

  @Test
  @DisplayName("Refresh Tokenを削除する")
  void deletesToken() {

    when(redisTemplate.delete(REDIS_KEY)).thenReturn(true);

    assertThat(repository.delete(TOKEN_HASH)).isTrue();

    verify(redisTemplate).delete(REDIS_KEY);
  }

  @Test
  @DisplayName("存在しないTokenの削除結果はfalseとなる")
  void returnsFalseForMissingDeletion() {

    when(redisTemplate.delete(REDIS_KEY)).thenReturn(false);

    assertThat(repository.delete(TOKEN_HASH)).isFalse();
  }

  @Test
  @DisplayName("削除結果がnullの場合は例外を送出する")
  void rejectsNullDeletionResult() {

    when(redisTemplate.delete(REDIS_KEY)).thenReturn(null);

    assertThatThrownBy(() -> repository.delete(TOKEN_HASH))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Refresh token deletion returned no result.");
  }

  @ParameterizedTest
  @MethodSource("invalidHashes")
  @DisplayName("不正なHashではRedisにアクセスしない")
  void rejectsInvalidHash(String hash) {

    assertThatThrownBy(() -> repository.save(hash, METADATA))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> repository.find(hash)).isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> repository.delete(hash)).isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(redisTemplate, valueOperations);
  }

  @Test
  @DisplayName("Metadataがnullの場合はRedisにアクセスしない")
  void rejectsNullMetadata() {

    assertThatThrownBy(() -> repository.save(TOKEN_HASH, null))
        .isInstanceOf(NullPointerException.class);

    verifyNoInteractions(redisTemplate, valueOperations);
  }

  @Test
  @DisplayName("Redis通信障害を正常な取得結果に変換しない")
  void propagatesRedisFailure() {

    RedisConnectionFailureException failure =
        new RedisConnectionFailureException("Redis unavailable.");

    when(redisTemplate.execute(ArgumentMatchers.<RedisScript<String>>any(), eq(List.of(REDIS_KEY))))
        .thenThrow(failure);

    assertThatThrownBy(() -> repository.find(TOKEN_HASH)).isSameAs(failure);
  }

  private void mockLookupResult(String result) {

    when(redisTemplate.execute(ArgumentMatchers.<RedisScript<String>>any(), eq(List.of(REDIS_KEY))))
        .thenReturn(result);
  }

  private static Stream<String> invalidHashes() {

    return Stream.of(
        null,
        "",
        " ",
        "a".repeat(63),
        "a".repeat(65),
        "A".repeat(64),
        "g".repeat(64),
        "invalid-hash");
  }

  private static Stream<String> invalidJsonValues() {

    return Stream.of(
        "",
        " ",
        "invalid-json",
        "null",
        "[]",
        "{}",
        VALID_JSON + "{}",
        "a".repeat(1025),
        VALID_JSON.replace("\"userId\": 1", "\"userId\": \"1\""),
        VALID_JSON.replace("\"userId\": 1", "\"userId\": 1.5"),
        VALID_JSON.replace("\"userId\": 1", "\"userId\": 0"),
        VALID_JSON.replace("\"userId\": 1", "\"userId\": -1"),
        VALID_JSON.replace("\"userId\": 1", "\"userId\": 9223372036854775808"),
        VALID_JSON.replace("\"userId\": 1", "\"userId\": null"),
        VALID_JSON.replace("\"userId\": 1", "\"userId\": 1, \"userId\": 2"),
        VALID_JSON.replace("\"userId\": 1", "\"unknownId\": 1"),
        VALID_JSON.replace("\"userId\": 1", "\"userId\": 1, \"unknown\": true"),
        VALID_JSON.replace(FAMILY_ID.toString(), "invalid-uuid"),
        VALID_JSON.replace(
            FAMILY_ID.toString(), FAMILY_ID.toString().toUpperCase(java.util.Locale.ROOT)),
        VALID_JSON.replace("2026-12-13T07:00:00Z", "invalid-time"),
        VALID_JSON.replace("2026-12-13T07:01:00Z", "2026-12-13T07:00:00Z"),
        VALID_JSON.replace("2026-12-13T07:01:00Z", "2026-12-21T07:00:00Z"),

        // Family IDの型検証
        VALID_JSON.replace("\"" + FAMILY_ID + "\"", "123"),
        VALID_JSON.replace("\"" + FAMILY_ID + "\"", "null"),
        VALID_JSON.replace("\"" + FAMILY_ID + "\"", "[]"),

        // 発行日時の型検証
        VALID_JSON.replace("\"2026-12-13T07:00:00Z\"", "123"),
        VALID_JSON.replace("\"2026-12-13T07:00:00Z\"", "null"),
        VALID_JSON.replace("\"2026-12-13T07:00:00Z\"", "{}"),

        // 有効期限の型検証
        VALID_JSON.replace("\"2026-12-13T07:01:00Z\"", "123"),
        VALID_JSON.replace("\"2026-12-13T07:01:00Z\"", "null"),
        VALID_JSON.replace("\"2026-12-13T07:01:00Z\"", "[]"));
  }
}
