package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.EmailVerificationProperties;
import com.sisa.domain.auth.verification.VerificationResendResult;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

@ExtendWith(MockitoExtension.class)
@DisplayName("メール認証リポジトリ単体テスト")
class EmailVerificationRepositoryTest {

  private static final long USER_ID = 42L;

  private static final String CODE_HASH = "a".repeat(64);

  private static final String SECRET = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

  private static final List<String> KEYS =
      List.of(
          "auth:email-verification:42",
          "auth:email-verification:cooldown:42",
          "auth:email-verification:resend-count:42");

  @Mock private StringRedisTemplate redisTemplate;

  private EmailVerificationRepository repository;

  @BeforeEach
  void setUp() {

    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            Duration.ofMinutes(5), 5, SECRET, Duration.ofSeconds(60), Duration.ofHours(1), 3);

    repository = new EmailVerificationRepository(redisTemplate, properties);
  }

  @ParameterizedTest
  @CsvSource({"0, SUCCESS", "1, DUPLICATE_CODE", "2, COOLDOWN", "3, LIMIT_EXCEEDED"})
  @DisplayName("Lua Scriptの戻り値を再発行結果に正しく変換する")
  void mapsResendScriptResult(long scriptResult, VerificationResendResult expectedResult) {

    mockScriptResult(scriptResult);

    assertThat(repository.resend(USER_ID, CODE_HASH)).isEqualTo(expectedResult);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(longs = {-1L, 4L})
  @DisplayName("Lua Scriptの予期しない戻り値を拒否する")
  void rejectsUnexpectedScriptResult(Long scriptResult) {

    mockScriptResult(scriptResult);

    assertThatThrownBy(() -> repository.resend(USER_ID, CODE_HASH))
        .isInstanceOf(IllegalStateException.class);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("不正なユーザーIDではRedisにアクセスしない")
  void rejectsInvalidUserId(long userId) {

    assertThatThrownBy(() -> repository.resend(userId, CODE_HASH))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("User ID must be positive");

    verifyNoInteractions(redisTemplate);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"abc", "ABCDEFGHIJKLMNOPQRSTUVWXYZ", "invalid-hash"})
  @DisplayName("不正なHMACではRedisにアクセスしない")
  void rejectsInvalidCodeHash(String codeHash) {

    assertThatThrownBy(() -> repository.resend(USER_ID, codeHash))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("64 hexadecimal characters");

    verifyNoInteractions(redisTemplate);
  }

  @Test
  @DisplayName("Redis接続障害を正常な再発行結果に変換しない")
  void propagatesRedisConnectionFailure() {

    RedisConnectionFailureException failure =
        new RedisConnectionFailureException("Redis connection failed.");

    when(redisTemplate.<Long>execute(
            any(), eq(KEYS), eq(CODE_HASH), eq("300000"), eq("60000"), eq("3600000"), eq("3")))
        .thenThrow(failure);

    assertThatThrownBy(() -> repository.resend(USER_ID, CODE_HASH)).isSameAs(failure);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidDurations")
  @DisplayName("不正な有効期限の設定値を拒否する")
  void rejectsInvalidDuration(String description, Duration duration, String expectedMessage) {

    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            duration, 5, SECRET, Duration.ofSeconds(60), Duration.ofHours(1), 3);

    assertThatThrownBy(() -> new EmailVerificationRepository(redisTemplate, properties))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(expectedMessage);

    verifyNoInteractions(redisTemplate);
  }

  @ParameterizedTest
  @CsvSource({"0, 3, Maximum verification attempts", "5, 0, Maximum verification resends"})
  @DisplayName("認証失敗回数または再発行回数の不正な設定値を拒否する")
  void rejectsInvalidAttemptOrResendLimit(int maxAttempts, int maxResends, String expectedMessage) {

    EmailVerificationProperties properties =
        new EmailVerificationProperties(
            Duration.ofMinutes(5),
            maxAttempts,
            SECRET,
            Duration.ofSeconds(60),
            Duration.ofHours(1),
            maxResends);

    assertThatThrownBy(() -> new EmailVerificationRepository(redisTemplate, properties))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(expectedMessage);

    verifyNoInteractions(redisTemplate);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(longs = {2L})
  @DisplayName("初回発行Lua Scriptの予期しない戻り値を拒否する")
  void rejectsUnexpectedIssueScriptResult(Long scriptResult) {

    when(redisTemplate.<Long>execute(any(), eq(KEYS), eq(CODE_HASH), eq("300000"), eq("60000")))
        .thenReturn(scriptResult);

    assertThatThrownBy(() -> repository.save(USER_ID, CODE_HASH))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(
            scriptResult == null
                ? "issue script returned no result"
                : "Unexpected email verification issue result");
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(longs = {4L})
  @DisplayName("認証検証Lua Scriptの予期しない戻り値を拒否する")
  void rejectsUnexpectedVerifyScriptResult(Long scriptResult) {

    when(redisTemplate.<Long>execute(
            any(), eq(List.of("auth:email-verification:42")), eq(CODE_HASH), eq("5")))
        .thenReturn(scriptResult);

    assertThatThrownBy(() -> repository.verify(USER_ID, CODE_HASH))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(
            scriptResult == null
                ? "verification script returned no result"
                : "Unexpected email verification result");
  }

  private void mockScriptResult(Long result) {

    when(redisTemplate.<Long>execute(
            any(), eq(KEYS), eq(CODE_HASH), eq("300000"), eq("60000"), eq("3600000"), eq("3")))
        .thenReturn(result);
  }

  private static Stream<Arguments> invalidDurations() {

    return Stream.of(
        Arguments.of("有効期限がnull", null, "must be positive"),
        Arguments.of("有効期限が負の値", Duration.ofSeconds(-1), "must be positive"),
        Arguments.of("有効期限が0", Duration.ZERO, "must be positive"),
        Arguments.of("有効期限が1ミリ秒未満", Duration.ofNanos(1), "outside the supported millisecond range"),
        Arguments.of(
            "有効期限がLuaの安全な整数範囲を超える",
            Duration.ofMillis(9_007_199_254_740_992L),
            "outside the supported millisecond range"));
  }
}
