package com.sisa.domain.auth.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Rate Limiting結果の単体テスト")
class RateLimitResultTest {

  @Test
  @DisplayName("許可されたリクエストの待機時間は0秒になる")
  void createsPermittedResult() {

    RateLimitResult result = RateLimitResult.permitted();

    assertThat(result.allowed()).isTrue();
    assertThat(result.retryAfterMillis()).isZero();
    assertThat(result.retryAfterSeconds()).isZero();
  }

  @ParameterizedTest
  @CsvSource({
    "1, 1",
    "2, 1",
    "999, 1",
    "1000, 1",
    "1001, 2",
    "1999, 2",
    "2000, 2",
    "2001, 3",
    "45300, 46",
    "60000, 60",
    "60001, 61",
    "9007199254740991, 9007199254741",
    "9223372036854775807, 9223372036854776"
  })
  @DisplayName("Retry-Afterを秒単位に切り上げる")
  void roundsRetryAfterSeconds(long millis, long expectedSeconds) {

    RateLimitResult result = RateLimitResult.rejected(millis);

    assertThat(result.allowed()).isFalse();

    assertThat(result.retryAfterSeconds()).isEqualTo(expectedSeconds);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  @DisplayName("拒否されたリクエストの不正な待機時間を拒否する")
  void rejectsInvalidRetryDelay(long millis) {

    assertThatThrownBy(() -> RateLimitResult.rejected(millis))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("許可されたリクエストに待機時間を設定できない")
  void rejectsRetryDelayForPermittedRequest() {

    assertThatThrownBy(() -> new RateLimitResult(true, 1000))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("拒否されたリクエストの待機時間をミリ秒単位で保持する")
  void preservesRetryAfterMillis() {

    RateLimitResult result = RateLimitResult.rejected(12345L);

    assertThat(result.allowed()).isFalse();

    assertThat(result.retryAfterMillis()).isEqualTo(12345L);

    assertThat(result.retryAfterSeconds()).isEqualTo(13L);
  }

  @Test
  @DisplayName("許可されたリクエストに負の待機時間を設定できない")
  void rejectsNegativeDelayForPermittedRequest() {

    assertThatThrownBy(() -> new RateLimitResult(true, -1L))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
