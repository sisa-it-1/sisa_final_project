package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.google.GoogleChallengePurpose;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

@DisplayName("Google Challenge Repository単体テスト")
class GoogleChallengeRepositoryTest {

  private static final String CHALLENGE_HASH = "a".repeat(64);

  private static final String NONCE_HASH = "b".repeat(64);

  private static final String KEY = "auth:google:challenge:v1:" + CHALLENGE_HASH;

  private static final String VALUE = "LOGIN:" + NONCE_HASH;

  private static final Duration TTL = Duration.ofMinutes(5);

  private StringRedisTemplate redisTemplate;

  private ValueOperations<String, String> valueOperations;

  private GoogleChallengeRepository repository;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {

    redisTemplate = mock(StringRedisTemplate.class);

    valueOperations = mock(ValueOperations.class);

    when(redisTemplate.opsForValue()).thenReturn(valueOperations);

    repository = new GoogleChallengeRepository(redisTemplate);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("保存結果を正しく返す")
  void save(boolean saved) {

    when(valueOperations.setIfAbsent(KEY, VALUE, TTL)).thenReturn(saved);

    assertThat(repository.save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL))
        .isEqualTo(saved);

    verify(valueOperations).setIfAbsent(KEY, VALUE, TTL);
  }

  @Test
  @DisplayName("保存結果がnullの場合は例外を送出する")
  void nullSaveResult() {

    when(valueOperations.setIfAbsent(KEY, VALUE, TTL)).thenReturn(null);

    assertThatThrownBy(
            () -> repository.save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("不正な引数ではRedisにアクセスしない")
  void invalidArguments() {

    assertThatThrownBy(
            () -> repository.save("invalid", NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () -> repository.save(CHALLENGE_HASH, "invalid", GoogleChallengePurpose.LOGIN, TTL))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                repository.save(
                    CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> repository.consume(null, NONCE_HASH, GoogleChallengePurpose.LOGIN))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () -> repository.consume(CHALLENGE_HASH, "A".repeat(64), GoogleChallengePurpose.LOGIN))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> repository.consume(CHALLENGE_HASH, NONCE_HASH, null))
        .isInstanceOf(NullPointerException.class);

    verifyNoInteractions(redisTemplate, valueOperations);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, 1L})
  @DisplayName("Lua Scriptの消費結果を正しく変換する")
  void consume(long result) {

    when(redisTemplate.execute(
            ArgumentMatchers.<RedisScript<Long>>any(), eq(List.of(KEY)), eq(VALUE)))
        .thenReturn(result);

    assertThat(repository.consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN))
        .isEqualTo(result == 1L);

    verify(redisTemplate)
        .execute(ArgumentMatchers.<RedisScript<Long>>any(), eq(List.of(KEY)), eq(VALUE));
  }

  @Test
  @DisplayName("不正または不明なLua Scriptの結果を拒否する")
  void invalidConsumeResults() {

    when(redisTemplate.execute(
            ArgumentMatchers.<RedisScript<Long>>any(), eq(List.of(KEY)), eq(VALUE)))
        .thenReturn(null, -1L, 2L);

    for (int index = 0; index < 3; index++) {

      assertThatThrownBy(
              () -> repository.consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN))
          .isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  @DisplayName("Redis通信障害を正常な保存・消費結果に変換しない")
  void redisFailure() {

    RedisConnectionFailureException failure =
        new RedisConnectionFailureException("Simulated Redis connection failure.");

    when(valueOperations.setIfAbsent(eq(KEY), eq(VALUE), any(Duration.class))).thenThrow(failure);

    when(redisTemplate.execute(
            ArgumentMatchers.<RedisScript<Long>>any(), eq(List.of(KEY)), eq(VALUE)))
        .thenThrow(failure);

    assertThatThrownBy(
            () -> repository.save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL))
        .isSameAs(failure);

    assertThatThrownBy(
            () -> repository.consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN))
        .isSameAs(failure);

    verify(valueOperations).setIfAbsent(KEY, VALUE, TTL);

    verify(redisTemplate)
        .execute(ArgumentMatchers.<RedisScript<Long>>any(), eq(List.of(KEY)), eq(VALUE));
  }
}
