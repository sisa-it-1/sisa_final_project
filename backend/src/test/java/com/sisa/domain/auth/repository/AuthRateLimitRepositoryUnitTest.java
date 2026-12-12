package com.sisa.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitResult;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

@ExtendWith(MockitoExtension.class)
@DisplayName("認証API Rate Limitingリポジトリ単体テスト")
class AuthRateLimitRepositoryUnitTest {

  private static final String IDENTIFIER_HASH = "a".repeat(64);

  private static final String REDIS_KEY = "auth:rate-limit:ip:signup:" + IDENTIFIER_HASH;

  private static final LimitPolicy POLICY = new LimitPolicy(3, Duration.ofMinutes(1));

  @Mock private StringRedisTemplate redisTemplate;

  private AuthRateLimitRepository repository;

  @BeforeEach
  void setUp() {

    repository = new AuthRateLimitRepository(redisTemplate);
  }

  @Test
  @DisplayName("Lua Scriptの戻り値が0の場合はリクエストを許可する")
  void permitsRequestWhenScriptReturnsZero() {

    mockScriptResult(0L);

    RateLimitResult result = consume();

    assertThat(result.allowed()).isTrue();

    assertThat(result.retryAfterMillis()).isZero();

    verify(redisTemplate)
        .execute(
            ArgumentMatchers.<RedisScript<Long>>any(),
            eq(List.of(REDIS_KEY)),
            eq("3"),
            eq("60000"));
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, 999L, 1000L, 45001L, 60000L})
  @DisplayName("正の戻り値を待機時間として扱う")
  void rejectsRequestWithRetryDelay(long millis) {

    mockScriptResult(millis);

    RateLimitResult result = consume();

    assertThat(result.allowed()).isFalse();

    assertThat(result.retryAfterMillis()).isEqualTo(millis);
  }

  @Test
  @DisplayName("Lua Scriptの戻り値がnullの場合は例外を送出する")
  void rejectsNullScriptResult() {

    mockScriptResult(null);

    assertThatThrownBy(this::consume)
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Rate limit script returned no result.");
  }

  @ParameterizedTest
  @ValueSource(longs = {-1L, -1000L, 9007199254740992L, Long.MAX_VALUE})
  @DisplayName("Lua Scriptの不正な戻り値を拒否する")
  void rejectsInvalidScriptResult(long result) {

    mockScriptResult(result);

    assertThatThrownBy(this::consume)
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Unexpected rate limit script result.");
  }

  @Test
  @DisplayName("Lua Scriptの最大許容戻り値を処理できる")
  void acceptsMaximumSafeLuaInteger() {

    mockScriptResult(9007199254740991L);

    RateLimitResult result = consume();

    assertThat(result.allowed()).isFalse();

    assertThat(result.retryAfterMillis()).isEqualTo(9007199254740991L);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @MethodSource("invalidIdentifierHashes")
  @DisplayName("不正なHMAC識別子ではRedisにアクセスしない")
  void rejectsInvalidIdentifierHash(String hash) {

    assertThatThrownBy(
            () -> repository.consume(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, hash, POLICY))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(redisTemplate);
  }

  @ParameterizedTest
  @MethodSource("invalidPolicies")
  @DisplayName("不正な制限設定ではRedisにアクセスしない")
  void rejectsInvalidPolicy(LimitPolicy policy) {

    assertThatThrownBy(
            () ->
                repository.consume(
                    AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, IDENTIFIER_HASH, policy))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(redisTemplate);
  }

  @ParameterizedTest
  @NullSource
  @DisplayName("制限設定が存在しない場合はRedisにアクセスしない")
  void rejectsNullPolicy(LimitPolicy policy) {

    assertThatThrownBy(
            () ->
                repository.consume(
                    AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, IDENTIFIER_HASH, policy))
        .isInstanceOf(NullPointerException.class);

    verifyNoInteractions(redisTemplate);
  }

  @Test
  @DisplayName("APIが存在しない場合はRedisにアクセスしない")
  void rejectsNullEndpoint() {

    assertThatThrownBy(() -> repository.consume(null, RateLimitScope.IP, IDENTIFIER_HASH, POLICY))
        .isInstanceOf(NullPointerException.class);

    verifyNoInteractions(redisTemplate);
  }

  @Test
  @DisplayName("制限種別が存在しない場合はRedisにアクセスしない")
  void rejectsNullScope() {

    assertThatThrownBy(
            () -> repository.consume(AuthRateLimitEndpoint.SIGNUP, null, IDENTIFIER_HASH, POLICY))
        .isInstanceOf(NullPointerException.class);

    verifyNoInteractions(redisTemplate);
  }

  private void mockScriptResult(Long result) {

    when(redisTemplate.execute(
            ArgumentMatchers.<RedisScript<Long>>any(),
            eq(List.of(REDIS_KEY)),
            eq("3"),
            eq("60000")))
        .thenReturn(result);
  }

  private RateLimitResult consume() {

    return repository.consume(
        AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, IDENTIFIER_HASH, POLICY);
  }

  private static Stream<String> invalidIdentifierHashes() {

    return Stream.of(
        " ",
        "a".repeat(63),
        "a".repeat(65),
        "g".repeat(64),
        "A".repeat(64),
        "user@example.com",
        "192.0.2.10");
  }

  private static Stream<LimitPolicy> invalidPolicies() {

    return Stream.of(
        new LimitPolicy(0, Duration.ofMinutes(1)),
        new LimitPolicy(-1, Duration.ofMinutes(1)),
        new LimitPolicy(3, null),
        new LimitPolicy(3, Duration.ZERO),
        new LimitPolicy(3, Duration.ofSeconds(-1)),
        new LimitPolicy(3, Duration.ofNanos(1)),
        new LimitPolicy(3, Duration.ofNanos(1500000)),
        new LimitPolicy(3, Duration.ofMillis(9007199254740992L)));
  }
}
