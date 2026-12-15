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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("Refresh Token Record単体テスト")
class RefreshTokenRecordTest {

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final Instant ISSUED_AT = Instant.parse("2026-12-13T07:00:00.123Z");

  private static final Instant EXPIRES_AT = ISSUED_AT.plus(Duration.ofDays(7));

  @ParameterizedTest
  @EnumSource(RefreshTokenState.class)
  @DisplayName("許容されるToken状態でRecordを生成する")
  void createsValidRecord(RefreshTokenState state) {

    RefreshTokenRecord record = new RefreshTokenRecord(FAMILY_ID, state, ISSUED_AT, EXPIRES_AT);

    assertThat(record.familyId()).isEqualTo(FAMILY_ID);
    assertThat(record.state()).isEqualTo(state);
    assertThat(record.issuedAt()).isEqualTo(ISSUED_AT);
    assertThat(record.expiresAt()).isEqualTo(EXPIRES_AT);
    assertThat(record.ttl()).isEqualTo(Duration.ofDays(7));
  }

  @Test
  @DisplayName("Family IDがnullの場合は拒否する")
  void rejectsMissingFamilyId() {

    assertThatThrownBy(
            () -> new RefreshTokenRecord(null, RefreshTokenState.ACTIVE, ISSUED_AT, EXPIRES_AT))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("Token状態がnullの場合は拒否する")
  void rejectsMissingState() {

    assertThatThrownBy(() -> new RefreshTokenRecord(FAMILY_ID, null, ISSUED_AT, EXPIRES_AT))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("発行日時がnullの場合は拒否する")
  void rejectsMissingIssuedAt() {

    assertThatThrownBy(
            () -> new RefreshTokenRecord(FAMILY_ID, RefreshTokenState.ACTIVE, null, EXPIRES_AT))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("有効期限がnullの場合は拒否する")
  void rejectsMissingExpiresAt() {

    assertThatThrownBy(
            () -> new RefreshTokenRecord(FAMILY_ID, RefreshTokenState.ACTIVE, ISSUED_AT, null))
        .isInstanceOf(NullPointerException.class);
  }

  @ParameterizedTest
  @MethodSource("validTtls")
  @DisplayName("ミリ秒単位の残存有効期間を許可する")
  void acceptsValidTtl(Duration ttl) {

    RefreshTokenRecord record =
        new RefreshTokenRecord(FAMILY_ID, RefreshTokenState.ACTIVE, ISSUED_AT, ISSUED_AT.plus(ttl));

    assertThat(record.ttl()).isEqualTo(ttl);
  }

  @ParameterizedTest
  @MethodSource("invalidTtls")
  @DisplayName("不正なToken有効期間を拒否する")
  void rejectsInvalidTtl(Duration ttl) {

    assertThatThrownBy(
            () ->
                new RefreshTokenRecord(
                    FAMILY_ID, RefreshTokenState.ACTIVE, ISSUED_AT, ISSUED_AT.plus(ttl)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("ミリ秒未満の精度を持つ発行日時を拒否する")
  void rejectsSubMillisecondIssuedAt() {

    assertThatThrownBy(
            () ->
                new RefreshTokenRecord(
                    FAMILY_ID, RefreshTokenState.ACTIVE, ISSUED_AT.plusNanos(1), EXPIRES_AT))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("ミリ秒未満の精度を持つ有効期限を拒否する")
  void rejectsSubMillisecondExpiresAt() {

    assertThatThrownBy(
            () ->
                new RefreshTokenRecord(
                    FAMILY_ID, RefreshTokenState.ACTIVE, ISSUED_AT, EXPIRES_AT.minusNanos(1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Epochより前の時刻を拒否する")
  void rejectsTimeBeforeEpoch() {

    assertThatThrownBy(
            () ->
                new RefreshTokenRecord(
                    FAMILY_ID,
                    RefreshTokenState.ACTIVE,
                    Instant.EPOCH.minusMillis(1),
                    Instant.EPOCH.plusSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("対応範囲を超える日時を拒否する")
  void rejectsUnsupportedTime() {

    Instant unsupportedTime = Instant.ofEpochMilli(253402300800000L);

    assertThatThrownBy(
            () ->
                new RefreshTokenRecord(
                    FAMILY_ID,
                    RefreshTokenState.ACTIVE,
                    unsupportedTime.minusSeconds(1),
                    unsupportedTime))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("発行前の時刻は有効期間外と判定する")
  void rejectsTimeBeforeIssuance() {

    assertThat(createActiveRecord().isWithinLifetime(ISSUED_AT.minusNanos(1))).isFalse();
  }

  @Test
  @DisplayName("発行日時と同じ時刻は有効期間内と判定する")
  void acceptsIssuanceBoundary() {

    assertThat(createActiveRecord().isWithinLifetime(ISSUED_AT)).isTrue();
  }

  @Test
  @DisplayName("有効期限直前は有効期間内と判定する")
  void acceptsTimeBeforeExpiration() {

    assertThat(createActiveRecord().isWithinLifetime(EXPIRES_AT.minusNanos(1))).isTrue();
  }

  @Test
  @DisplayName("有効期限と同じ時刻は有効期間外と判定する")
  void rejectsExpirationBoundary() {

    assertThat(createActiveRecord().isWithinLifetime(EXPIRES_AT)).isFalse();
  }

  @Test
  @DisplayName("有効期限経過後は有効期間外と判定する")
  void rejectsTimeAfterExpiration() {

    assertThat(createActiveRecord().isWithinLifetime(EXPIRES_AT.plusSeconds(1))).isFalse();
  }

  @Test
  @DisplayName("使用済みTokenの情報を有効期限まで保持できる")
  void retainsUsedTokenMetadata() {

    RefreshTokenRecord record =
        new RefreshTokenRecord(FAMILY_ID, RefreshTokenState.USED, ISSUED_AT, EXPIRES_AT);

    assertThat(record.state()).isEqualTo(RefreshTokenState.USED);
    assertThat(record.isWithinLifetime(ISSUED_AT.plusSeconds(1))).isTrue();
    assertThat(record.expiresAt()).isEqualTo(EXPIRES_AT);
  }

  @Test
  @DisplayName("現在時刻がnullの場合は拒否する")
  void rejectsMissingCurrentTime() {

    assertThatThrownBy(() -> createActiveRecord().isWithinLifetime(null))
        .isInstanceOf(NullPointerException.class);
  }

  private static RefreshTokenRecord createActiveRecord() {

    return new RefreshTokenRecord(FAMILY_ID, RefreshTokenState.ACTIVE, ISSUED_AT, EXPIRES_AT);
  }

  private static Stream<Duration> validTtls() {

    return Stream.of(
        Duration.ofMillis(1),
        Duration.ofMillis(500),
        Duration.ofMillis(1500),
        Duration.ofSeconds(1),
        Duration.ofDays(1),
        Duration.ofDays(7));
  }

  private static Stream<Duration> invalidTtls() {

    return Stream.of(
        Duration.ZERO, Duration.ofMillis(-1), Duration.ofDays(7).plusMillis(1), Duration.ofDays(8));
  }
}
