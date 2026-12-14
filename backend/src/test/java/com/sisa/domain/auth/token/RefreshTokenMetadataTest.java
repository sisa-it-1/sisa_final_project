package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Refresh Token Metadata単体テスト")
class RefreshTokenMetadataTest {

  private static final Instant ISSUED_AT = Instant.parse("2026-12-13T07:00:00Z");

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  @Test
  @DisplayName("正常なMetadataを生成する")
  void createsValidMetadata() {

    RefreshTokenMetadata metadata =
        new RefreshTokenMetadata(1L, FAMILY_ID, ISSUED_AT, ISSUED_AT.plus(Duration.ofDays(7)));

    assertThat(metadata.userId()).isEqualTo(1L);

    assertThat(metadata.familyId()).isEqualTo(FAMILY_ID);

    assertThat(metadata.issuedAt()).isEqualTo(ISSUED_AT);

    assertThat(metadata.expiresAt()).isEqualTo(ISSUED_AT.plus(Duration.ofDays(7)));

    assertThat(metadata.ttl()).isEqualTo(Duration.ofDays(7));
  }

  @Test
  @DisplayName("Long型の最大会員IDを許可する")
  void acceptsMaximumUserId() {

    RefreshTokenMetadata metadata =
        new RefreshTokenMetadata(Long.MAX_VALUE, FAMILY_ID, ISSUED_AT, ISSUED_AT.plusSeconds(1));

    assertThat(metadata.userId()).isEqualTo(Long.MAX_VALUE);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("不正な会員IDを拒否する")
  void rejectsInvalidUserId(long userId) {

    assertThatThrownBy(
            () -> new RefreshTokenMetadata(userId, FAMILY_ID, ISSUED_AT, ISSUED_AT.plusSeconds(60)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("User ID must be positive.");
  }

  @Test
  @DisplayName("Token Family IDがnullの場合は拒否する")
  void rejectsMissingFamilyId() {

    assertThatThrownBy(
            () -> new RefreshTokenMetadata(1L, null, ISSUED_AT, ISSUED_AT.plusSeconds(60)))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("発行日時がnullの場合は拒否する")
  void rejectsMissingIssuedAt() {

    assertThatThrownBy(
            () -> new RefreshTokenMetadata(1L, FAMILY_ID, null, ISSUED_AT.plusSeconds(60)))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("有効期限がnullの場合は拒否する")
  void rejectsMissingExpiresAt() {

    assertThatThrownBy(() -> new RefreshTokenMetadata(1L, FAMILY_ID, ISSUED_AT, null))
        .isInstanceOf(NullPointerException.class);
  }

  @ParameterizedTest
  @MethodSource("validTtls")
  @DisplayName("許容範囲内のTTLを許可する")
  void acceptsValidTtl(Duration ttl) {

    RefreshTokenMetadata metadata =
        new RefreshTokenMetadata(1L, FAMILY_ID, ISSUED_AT, ISSUED_AT.plus(ttl));

    assertThat(metadata.ttl()).isEqualTo(ttl);
  }

  @ParameterizedTest
  @MethodSource("invalidTtls")
  @DisplayName("不正なTTLを拒否する")
  void rejectsInvalidTtl(Duration ttl) {

    assertThatThrownBy(
            () -> new RefreshTokenMetadata(1L, FAMILY_ID, ISSUED_AT, ISSUED_AT.plus(ttl)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Refresh token TTL is outside the supported range.");
  }

  private static Stream<Duration> validTtls() {

    return Stream.of(
        Duration.ofSeconds(1),
        Duration.ofMinutes(1),
        Duration.ofDays(1),
        Duration.ofDays(7).minusSeconds(1),
        Duration.ofDays(7));
  }

  private static Stream<Duration> invalidTtls() {

    return Stream.of(
        Duration.ZERO,
        Duration.ofSeconds(-1),
        Duration.ofMillis(500),
        Duration.ofMillis(1500),
        Duration.ofDays(7).plusSeconds(1),
        Duration.ofDays(8));
  }
}
