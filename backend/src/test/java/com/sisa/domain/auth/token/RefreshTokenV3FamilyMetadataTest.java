package com.sisa.domain.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.global.security.AuthScope;
import com.sisa.global.security.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("Refresh Token v3 Family Metadata単体テスト")
class RefreshTokenV3FamilyMetadataTest {

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private static final String TOKEN_HASH = "a".repeat(64);

  private static final Instant CREATED_AT = Instant.parse("2026-12-13T07:00:00.123Z");

  private static final Instant EXPIRES_AT = CREATED_AT.plus(Duration.ofDays(7));

  @Test
  @DisplayName("正常なFamily Metadataを生成する")
  void createsValidMetadata() {

    RefreshTokenV3FamilyMetadata metadata = createActiveFamily();

    assertThat(metadata.userId()).isEqualTo(1L);
    assertThat(metadata.familyId()).isEqualTo(FAMILY_ID);
    assertThat(metadata.status()).isEqualTo(RefreshTokenFamilyStatus.ACTIVE);
    assertThat(metadata.currentTokenHash()).isEqualTo(TOKEN_HASH);
    assertThat(metadata.createdAt()).isEqualTo(CREATED_AT);
    assertThat(metadata.expiresAt()).isEqualTo(EXPIRES_AT);
    assertThat(metadata.ttl()).isEqualTo(Duration.ofDays(7));
  }

  @Test
  @DisplayName("Long型の最大会員IDを許可する")
  void acceptsMaximumUserId() {

    RefreshTokenV3FamilyMetadata metadata =
        metadata(
            Long.MAX_VALUE,
            FAMILY_ID,
            RefreshTokenFamilyStatus.ACTIVE,
            TOKEN_HASH,
            CREATED_AT,
            EXPIRES_AT);

    assertThat(metadata.userId()).isEqualTo(Long.MAX_VALUE);
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("不正な会員IDを拒否する")
  void rejectsInvalidUserId(long userId) {

    assertThatThrownBy(
            () ->
                metadata(
                    userId,
                    FAMILY_ID,
                    RefreshTokenFamilyStatus.ACTIVE,
                    TOKEN_HASH,
                    CREATED_AT,
                    EXPIRES_AT))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Family IDがnullの場合は拒否する")
  void rejectsMissingFamilyId() {

    assertThatThrownBy(
            () ->
                metadata(
                    1L, null, RefreshTokenFamilyStatus.ACTIVE, TOKEN_HASH, CREATED_AT, EXPIRES_AT))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("Family状態がnullの場合は拒否する")
  void rejectsMissingStatus() {

    assertThatThrownBy(() -> metadata(1L, FAMILY_ID, null, TOKEN_HASH, CREATED_AT, EXPIRES_AT))
        .isInstanceOf(NullPointerException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "invalid", "ABCDEF"})
  @DisplayName("不正なToken Hashを拒否する")
  void rejectsInvalidHash(String tokenHash) {

    assertThatThrownBy(
            () ->
                metadata(
                    1L,
                    FAMILY_ID,
                    RefreshTokenFamilyStatus.ACTIVE,
                    tokenHash,
                    CREATED_AT,
                    EXPIRES_AT))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @MethodSource("invalidHashes")
  @DisplayName("Hashの文字種および長さを検証する")
  void validatesHashFormat(String tokenHash) {

    assertThatThrownBy(
            () ->
                metadata(
                    1L,
                    FAMILY_ID,
                    RefreshTokenFamilyStatus.ACTIVE,
                    tokenHash,
                    CREATED_AT,
                    EXPIRES_AT))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("作成日時がnullの場合は拒否する")
  void rejectsMissingCreatedAt() {

    assertThatThrownBy(
            () ->
                metadata(
                    1L, FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, TOKEN_HASH, null, EXPIRES_AT))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("有効期限がnullの場合は拒否する")
  void rejectsMissingExpiresAt() {

    assertThatThrownBy(
            () ->
                metadata(
                    1L, FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, TOKEN_HASH, CREATED_AT, null))
        .isInstanceOf(NullPointerException.class);
  }

  @ParameterizedTest
  @MethodSource("validTtls")
  @DisplayName("許容範囲内のFamily有効期間を許可する")
  void acceptsValidTtl(Duration ttl) {

    RefreshTokenV3FamilyMetadata metadata =
        metadata(
            1L,
            FAMILY_ID,
            RefreshTokenFamilyStatus.ACTIVE,
            TOKEN_HASH,
            CREATED_AT,
            CREATED_AT.plus(ttl));

    assertThat(metadata.ttl()).isEqualTo(ttl);
  }

  @ParameterizedTest
  @MethodSource("invalidTtls")
  @DisplayName("不正なFamily有効期間を拒否する")
  void rejectsInvalidTtl(Duration ttl) {

    assertThatThrownBy(
            () ->
                metadata(
                    1L,
                    FAMILY_ID,
                    RefreshTokenFamilyStatus.ACTIVE,
                    TOKEN_HASH,
                    CREATED_AT,
                    CREATED_AT.plus(ttl)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("Family作成前の時刻では有効と判定しない")
  void rejectsTimeBeforeCreation() {

    assertThat(createActiveFamily().isActiveAt(CREATED_AT.minusNanos(1))).isFalse();
  }

  @Test
  @DisplayName("Family作成日時と同じ時刻では有効と判定する")
  void acceptsCreationBoundary() {

    assertThat(createActiveFamily().isActiveAt(CREATED_AT)).isTrue();
  }

  @Test
  @DisplayName("有効期限直前では有効と判定する")
  void acceptsTimeBeforeExpiration() {

    assertThat(createActiveFamily().isActiveAt(EXPIRES_AT.minusNanos(1))).isTrue();
  }

  @Test
  @DisplayName("有効期限と同じ時刻では無効と判定する")
  void rejectsExpirationBoundary() {

    assertThat(createActiveFamily().isActiveAt(EXPIRES_AT)).isFalse();
  }

  @Test
  @DisplayName("有効期限経過後は無効と判定する")
  void rejectsTimeAfterExpiration() {

    assertThat(createActiveFamily().isActiveAt(EXPIRES_AT.plusSeconds(1))).isFalse();
  }

  @Test
  @DisplayName("失効済みFamilyは有効期間内でも拒否する")
  void rejectsRevokedFamily() {

    RefreshTokenV3FamilyMetadata metadata =
        metadata(
            1L, FAMILY_ID, RefreshTokenFamilyStatus.REVOKED, TOKEN_HASH, CREATED_AT, EXPIRES_AT);

    assertThat(metadata.isActiveAt(CREATED_AT.plusSeconds(1))).isFalse();

    assertThat(metadata.currentTokenHash()).isEqualTo(TOKEN_HASH);
    assertThat(metadata.expiresAt()).isEqualTo(EXPIRES_AT);
  }

  @Test
  @DisplayName("現在時刻がnullの場合は拒否する")
  void rejectsMissingCurrentTime() {

    assertThatThrownBy(() -> createActiveFamily().isActiveAt(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("toStringにToken Hashや識別情報を含めない")
  void protectsSensitiveInformation() {

    assertThat(createActiveFamily().toString())
        .contains("REDACTED")
        .doesNotContain(TOKEN_HASH, FAMILY_ID.toString(), "userId=");
  }

  private static RefreshTokenV3FamilyMetadata createActiveFamily() {

    return metadata(
        1L, FAMILY_ID, RefreshTokenFamilyStatus.ACTIVE, TOKEN_HASH, CREATED_AT, EXPIRES_AT);
  }

  private static Stream<String> invalidHashes() {

    return Stream.of("a".repeat(63), "a".repeat(65), "A".repeat(64), "g".repeat(64));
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
        Duration.ofDays(7).plusMillis(1),
        Duration.ofDays(8));
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, Long.MAX_VALUE})
  @DisplayName("TENANT Scopeの会社IDを保持する")
  void preservesTenantContext(long tenantId) {

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            1L,
            FAMILY_ID,
            RefreshTokenFamilyStatus.ACTIVE,
            TOKEN_HASH,
            CREATED_AT,
            EXPIRES_AT,
            TenantContext.tenant(tenantId));

    assertThat(family.tenantContext().scope()).isEqualTo(AuthScope.TENANT);

    assertThat(family.tenantContext().tenantId()).isEqualTo(tenantId);

    assertThat(family.isActiveAt(CREATED_AT)).isTrue();
  }

  @Test
  @DisplayName("認証コンテキストがnullの場合は拒否する")
  void rejectsMissingTenantContext() {

    assertThatThrownBy(
            () ->
                new RefreshTokenV3FamilyMetadata(
                    1L,
                    FAMILY_ID,
                    RefreshTokenFamilyStatus.ACTIVE,
                    TOKEN_HASH,
                    CREATED_AT,
                    EXPIRES_AT,
                    null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("文字列表現に会社IDやFamily IDを含めない")
  void redactsTenantContext() {

    RefreshTokenV3FamilyMetadata family =
        new RefreshTokenV3FamilyMetadata(
            1L,
            FAMILY_ID,
            RefreshTokenFamilyStatus.ACTIVE,
            TOKEN_HASH,
            CREATED_AT,
            EXPIRES_AT,
            TenantContext.tenant(987654321L));

    assertThat(family.toString())
        .contains("REDACTED")
        .doesNotContain("987654321", TOKEN_HASH, FAMILY_ID.toString());
  }

  private static RefreshTokenV3FamilyMetadata metadata(
      long userId,
      UUID familyId,
      RefreshTokenFamilyStatus status,
      String tokenHash,
      Instant createdAt,
      Instant expiresAt) {

    return new RefreshTokenV3FamilyMetadata(
        userId, familyId, status, tokenHash, createdAt, expiresAt, TenantContext.account());
  }
}
