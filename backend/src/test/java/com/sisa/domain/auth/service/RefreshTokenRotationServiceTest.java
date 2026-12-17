package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.repository.RefreshTokenV3RotationResult;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRotationStatus;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.QueryTimeoutException;

@DisplayName("Refresh Token Rotationサービス単体テスト")
class RefreshTokenRotationServiceTest {

  private static final String OLD = "A".repeat(43);

  private static final String NEXT = "B".repeat(42) + "A";

  private static final String THIRD = "C".repeat(42) + "A";

  private static final String OLD_HASH = "a".repeat(64);

  private static final String NEXT_HASH = "b".repeat(64);

  private static final String THIRD_HASH = "c".repeat(64);

  private static final Instant NOW = Instant.parse("2026-12-13T07:00:00.123Z");

  private static final Instant END = NOW.plusSeconds(60);

  private static final UUID FAMILY = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  private RefreshTokenGenerator generator;

  private RefreshTokenHasher hasher;

  private RefreshTokenV3Repository repository;

  private RefreshTokenService service;

  @BeforeEach
  void setUp() {

    generator = mock(RefreshTokenGenerator.class);

    hasher = mock(RefreshTokenHasher.class);

    repository = mock(RefreshTokenV3Repository.class);

    service =
        new RefreshTokenService(
            new RefreshTokenProperties(Duration.ofDays(7)),
            generator,
            hasher,
            repository,
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  @DisplayName("Rotation成功時に会員IDと新しいTokenと既存Familyの有効期限を返す")
  void rotatesToken() {

    candidate();

    when(repository.rotate(OLD_HASH, NEXT_HASH, NOW)).thenReturn(success(END));

    RotatedRefreshToken rotated = service.rotateRefreshToken(OLD);

    assertThat(rotated.userId()).isEqualTo(1L);

    IssuedRefreshToken token = rotated.refreshToken();

    assertThat(token.tokenValue()).isEqualTo(NEXT);

    assertThat(token.familyId()).isEqualTo(FAMILY);

    assertThat(token.issuedAt()).isEqualTo(NOW);

    assertThat(token.expiresAt()).isEqualTo(END);

    verify(repository).rotate(OLD_HASH, NEXT_HASH, NOW);

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("Rotation結果のLong.MAX_VALUEの会員IDを保持する")
  void retainsMaximumUserId() {

    candidate();

    when(repository.rotate(OLD_HASH, NEXT_HASH, NOW))
        .thenReturn(
            new RefreshTokenV3RotationResult(
                RefreshTokenRotationStatus.ROTATED,
                Optional.of(
                    new VerifiedRefreshTokenV3(
                        Long.MAX_VALUE, FAMILY, NOW, END, TenantContext.tenant(Long.MAX_VALUE)))));

    RotatedRefreshToken rotated = service.rotateRefreshToken(OLD);

    assertThat(rotated.userId()).isEqualTo(Long.MAX_VALUE);

    assertThat(rotated.tenantContext()).isEqualTo(TenantContext.tenant(Long.MAX_VALUE));

    assertThat(rotated.refreshToken()).isEqualTo(new IssuedRefreshToken(NEXT, FAMILY, NOW, END));

    verify(repository).rotate(OLD_HASH, NEXT_HASH, NOW);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @EnumSource(
      value = RefreshTokenRotationStatus.class,
      names = {"INVALID", "EXPIRED", "REVOKED", "REUSE_DETECTED"})
  @DisplayName("無効なRotation結果を共通の401エラーとして扱い再試行しない")
  void rejectsInvalidResult(RefreshTokenRotationStatus status) {

    candidate();

    when(repository.rotate(OLD_HASH, NEXT_HASH, NOW)).thenReturn(failure(status));

    assertFailure(AuthErrorCode.REFRESH_TOKEN_INVALID);

    verify(generator).generate();

    verify(repository).rotate(OLD_HASH, NEXT_HASH, NOW);

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("確定したHash衝突のみ再試行する")
  void retriesCollision() {

    candidate();

    when(generator.generate()).thenReturn(NEXT, THIRD);

    when(hasher.hash(THIRD)).thenReturn(THIRD_HASH);

    when(repository.rotate(OLD_HASH, NEXT_HASH, NOW))
        .thenReturn(failure(RefreshTokenRotationStatus.TOKEN_COLLISION));

    when(repository.rotate(OLD_HASH, THIRD_HASH, NOW)).thenReturn(success(END));

    RotatedRefreshToken rotated = service.rotateRefreshToken(OLD);

    assertThat(rotated.userId()).isEqualTo(1L);

    assertThat(rotated.refreshToken().tokenValue()).isEqualTo(THIRD);

    assertThat(rotated.refreshToken().familyId()).isEqualTo(FAMILY);

    assertThat(rotated.refreshToken().issuedAt()).isEqualTo(NOW);

    assertThat(rotated.refreshToken().expiresAt()).isEqualTo(END);

    verify(generator, times(2)).generate();

    verify(repository).rotate(OLD_HASH, NEXT_HASH, NOW);

    verify(repository).rotate(OLD_HASH, THIRD_HASH, NOW);

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("3回のHash衝突後に失敗する")
  void exhaustsCollisions() {

    candidate();

    when(repository.rotate(OLD_HASH, NEXT_HASH, NOW))
        .thenReturn(failure(RefreshTokenRotationStatus.TOKEN_COLLISION));

    assertFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(generator, times(3)).generate();

    verify(repository, times(3)).rotate(OLD_HASH, NEXT_HASH, NOW);

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("Redisタイムアウト後に自動再試行しない")
  void rejectsTimeout() {

    candidate();

    when(repository.rotate(OLD_HASH, NEXT_HASH, NOW))
        .thenThrow(new QueryTimeoutException(OLD + NEXT_HASH));

    assertFailure(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

    verify(generator).generate();

    verify(repository).rotate(OLD_HASH, NEXT_HASH, NOW);

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("予期しないRedis結果を内部エラーとして扱う")
  void rejectsInternalFailure() {

    candidate();

    when(repository.rotate(OLD_HASH, NEXT_HASH, NOW))
        .thenThrow(new IllegalStateException(OLD + NEXT_HASH));

    assertFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(repository).rotate(OLD_HASH, NEXT_HASH, NOW);

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("Rotation処理中に期限が切れたTokenを返さない")
  void rejectsExpiredSuccess() {

    candidate();

    when(repository.rotate(OLD_HASH, NEXT_HASH, NOW)).thenReturn(success(NOW));

    assertFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(repository).rotate(OLD_HASH, NEXT_HASH, NOW);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "invalid", "header.payload.signature"})
  @DisplayName("不正なToken形式でRedisにアクセスしない")
  void rejectsMalformedInput(String input) {

    assertThatThrownBy(() -> service.rotateRefreshToken(input))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));

    verifyNoInteractions(generator, hasher, repository);
  }

  @Test
  @DisplayName("乱数生成失敗時にRedisにアクセスしない")
  void rejectsGeneratorFailure() {

    when(hasher.hash(OLD)).thenReturn(OLD_HASH);

    when(generator.generate()).thenThrow(new IllegalStateException("Generation failed."));

    assertFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("新規TokenのHash生成失敗時にRedisにアクセスしない")
  void rejectsHasherFailure() {

    when(hasher.hash(OLD)).thenReturn(OLD_HASH);

    when(generator.generate()).thenReturn(NEXT);

    when(hasher.hash(NEXT)).thenThrow(new IllegalStateException("Hashing failed."));

    assertFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verifyNoInteractions(repository);
  }

  private void candidate() {

    when(hasher.hash(OLD)).thenReturn(OLD_HASH);

    when(generator.generate()).thenReturn(NEXT);

    when(hasher.hash(NEXT)).thenReturn(NEXT_HASH);
  }

  private static RefreshTokenV3RotationResult success(Instant expiresAt) {

    return new RefreshTokenV3RotationResult(
        RefreshTokenRotationStatus.ROTATED,
        Optional.of(
            new VerifiedRefreshTokenV3(
                1L,
                FAMILY,
                expiresAt.equals(NOW) ? NOW.minusMillis(1) : NOW,
                expiresAt,
                TenantContext.tenant(Long.MAX_VALUE))));
  }

  private static RefreshTokenV3RotationResult failure(RefreshTokenRotationStatus status) {

    return new RefreshTokenV3RotationResult(status, Optional.empty());
  }

  private void assertFailure(AuthErrorCode expected) {

    assertThatThrownBy(() -> service.rotateRefreshToken(OLD))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expected);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString()).doesNotContain(OLD, NEXT, OLD_HASH, NEXT_HASH);
            });
  }
}
