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
import com.sisa.domain.auth.repository.TenantContextChangeResult;
import com.sisa.domain.auth.repository.TenantContextChangeStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RotatedRefreshToken;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.TenantContext;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

@DisplayName("会社コンテキスト変更Refresh Tokenサービス単体テスト")
class TenantContextRefreshTokenServiceTest {
  private static final long USER = Long.MAX_VALUE;
  private static final UUID SID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final String OLD = "A".repeat(43);
  private static final String NEXT = "B".repeat(42) + "A";
  private static final String THIRD = "C".repeat(42) + "A";
  private static final String FOURTH = "D".repeat(42) + "A";
  private static final String OLD_HASH = "a".repeat(64);
  private static final String NEXT_HASH = "b".repeat(64);
  private static final String THIRD_HASH = "c".repeat(64);
  private static final String FOURTH_HASH = "d".repeat(64);
  private static final Instant NOW = Instant.parse("2026-12-17T09:00:00.123Z");
  private static final Instant END = NOW.plusSeconds(60);
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext A = TenantContext.tenant(101L);
  private static final TenantContext B = TenantContext.tenant(Long.MAX_VALUE);
  private static final AuthenticatedSession SESSION = new AuthenticatedSession(USER, SID, ACCOUNT);

  private final RefreshTokenGenerator generator = mock(RefreshTokenGenerator.class);
  private final RefreshTokenHasher hasher = mock(RefreshTokenHasher.class);
  private final RefreshTokenV3Repository repository = mock(RefreshTokenV3Repository.class);
  private final RefreshTokenService service = service(Clock.fixed(NOW, ZoneOffset.UTC));

  static Stream<Arguments> contexts() {
    return Stream.of(Arguments.of(ACCOUNT, A), Arguments.of(A, B), Arguments.of(B, ACCOUNT));
  }

  @ParameterizedTest
  @MethodSource("contexts")
  @DisplayName("Context変更結果のFamilyと絶対有効期限を維持する")
  void changesContext(TenantContext expected, TenantContext target) {
    AuthenticatedSession session = new AuthenticatedSession(USER, SID, expected);
    prepare();
    when(repository.changeTenantContext(OLD_HASH, NEXT_HASH, NOW, session, target))
        .thenReturn(success(target));
    RotatedRefreshToken changed = service.changeTenantContext(OLD, session, target);
    assertThat(changed.userId()).isEqualTo(USER);
    assertThat(changed.tenantContext()).isEqualTo(target);
    assertThat(changed.refreshToken().tokenValue()).isEqualTo(NEXT);
    assertThat(changed.refreshToken().familyId()).isEqualTo(SID);
    assertThat(changed.refreshToken().issuedAt()).isEqualTo(NOW);
    assertThat(changed.refreshToken().expiresAt()).isEqualTo(END);
    verify(repository).changeTenantContext(OLD_HASH, NEXT_HASH, NOW, session, target);
    verify(generator).generate();
    verify(hasher).hash(OLD);
    verify(hasher).hash(NEXT);
    verifyNoMoreInteractions(repository, generator, hasher);
  }

  @ParameterizedTest
  @EnumSource(
      value = TenantContextChangeStatus.class,
      names = {"INVALID", "EXPIRED", "REVOKED", "REUSE_DETECTED"})
  @DisplayName("無効なToken状態は401とし再試行しない")
  void rejectsInvalidStatus(TenantContextChangeStatus status) {
    prepare();
    stub(failure(status));
    assertFailure(AuthErrorCode.REFRESH_TOKEN_INVALID);
    verifySingleAttempt();
  }

  @Test
  @DisplayName("Context不一致は409とし再試行しない")
  void rejectsConflict() {
    prepare();
    stub(failure(TenantContextChangeStatus.CONTEXT_CONFLICT));
    assertFailure(AuthErrorCode.TENANT_CONTEXT_CONFLICT);
    verifySingleAttempt();
  }

  @Test
  @DisplayName("確定したHash衝突だけ新しい候補で再試行する")
  void retriesConfirmedCollision() {
    prepare();
    when(generator.generate()).thenReturn(NEXT, THIRD);
    when(hasher.hash(THIRD)).thenReturn(THIRD_HASH);
    stub(failure(TenantContextChangeStatus.TOKEN_COLLISION));
    when(repository.changeTenantContext(OLD_HASH, THIRD_HASH, NOW, SESSION, A))
        .thenReturn(success(A));
    assertThat(change().refreshToken().tokenValue()).isEqualTo(THIRD);
    verify(repository).changeTenantContext(OLD_HASH, NEXT_HASH, NOW, SESSION, A);
    verify(repository).changeTenantContext(OLD_HASH, THIRD_HASH, NOW, SESSION, A);
    verify(generator, times(2)).generate();
    verify(hasher).hash(OLD);
    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("3回のHash衝突後は処理を中止する")
  void stopsAfterThreeCollisions() {
    prepare();
    when(generator.generate()).thenReturn(NEXT, THIRD, FOURTH);
    when(hasher.hash(THIRD)).thenReturn(THIRD_HASH);
    when(hasher.hash(FOURTH)).thenReturn(FOURTH_HASH);
    TenantContextChangeResult collision = failure(TenantContextChangeStatus.TOKEN_COLLISION);
    stub(collision);
    when(repository.changeTenantContext(OLD_HASH, THIRD_HASH, NOW, SESSION, A))
        .thenReturn(collision);
    when(repository.changeTenantContext(OLD_HASH, FOURTH_HASH, NOW, SESSION, A))
        .thenReturn(collision);
    assertFailure(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verify(repository).changeTenantContext(OLD_HASH, NEXT_HASH, NOW, SESSION, A);
    verify(repository).changeTenantContext(OLD_HASH, THIRD_HASH, NOW, SESSION, A);
    verify(repository).changeTenantContext(OLD_HASH, FOURTH_HASH, NOW, SESSION, A);
    verify(generator, times(3)).generate();
    verify(hasher).hash(OLD);
    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        "x",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!"
      })
  @DisplayName("不正なToken形式はRedisアクセス前に拒否する")
  void rejectsInvalidToken(String raw) {
    assertThatThrownBy(() -> service.changeTenantContext(raw, SESSION, A))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error ->
                assertThat(error.getErrorCode()).isEqualTo(AuthErrorCode.REFRESH_TOKEN_INVALID));
    verifyNoInteractions(generator, hasher, repository);
  }

  @Test
  @DisplayName("Sessionがnullの場合は処理を開始しない")
  void rejectsNullSession() {
    assertThatThrownBy(() -> service.changeTenantContext(OLD, null, A))
        .isInstanceOf(NullPointerException.class);
    verifyNoInteractions(generator, hasher, repository);
  }

  @Test
  @DisplayName("変更先Contextがnullの場合は処理を開始しない")
  void rejectsNullTarget() {
    assertThatThrownBy(() -> service.changeTenantContext(OLD, SESSION, null))
        .isInstanceOf(NullPointerException.class);
    verifyNoInteractions(generator, hasher, repository);
  }

  static Stream<RuntimeException> infrastructureFailures() {
    return Stream.of(
        new QueryTimeoutException("timeout"),
        new RedisConnectionFailureException("connection failure"),
        new RedisSystemException("wrapped timeout", new SocketTimeoutException("timeout")));
  }

  @ParameterizedTest
  @MethodSource("infrastructureFailures")
  @DisplayName("Redis通信結果が不明な場合は503とし再試行しない")
  void rejectsInfrastructureFailure(RuntimeException failure) {
    prepare();
    when(repository.changeTenantContext(OLD_HASH, NEXT_HASH, NOW, SESSION, A)).thenThrow(failure);
    assertFailure(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);
    verifySingleAttempt();
  }

  @Test
  @DisplayName("Repository内部障害は500とし再試行しない")
  void rejectsRepositoryFailure() {
    prepare();
    when(repository.changeTenantContext(OLD_HASH, NEXT_HASH, NOW, SESSION, A))
        .thenThrow(new IllegalStateException("invalid snapshot"));
    assertFailure(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifySingleAttempt();
  }

  @Test
  @DisplayName("乱数生成障害ではRedisを更新しない")
  void rejectsGeneratorFailure() {
    when(hasher.hash(OLD)).thenReturn(OLD_HASH);
    when(generator.generate()).thenThrow(new IllegalStateException("generation failed"));
    assertFailure(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyNoInteractions(repository);
    verify(generator).generate();
  }

  @Test
  @DisplayName("旧TokenのHash化障害ではRedisを更新しない")
  void rejectsOldHashFailure() {
    when(hasher.hash(OLD)).thenThrow(new IllegalStateException("hash failed"));
    assertFailure(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyNoInteractions(repository, generator);
  }

  @Test
  @DisplayName("新TokenのHash化障害ではRedisを更新しない")
  void rejectsNewHashFailure() {
    prepare();
    when(hasher.hash(NEXT)).thenThrow(new IllegalStateException("hash failed"));
    assertFailure(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifyNoInteractions(repository);
    verify(generator).generate();
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("更新後の時刻が有効期間外の場合はTokenを返さない")
  void rejectsInvalidLifetime(boolean expired) {
    Clock changing = mock(Clock.class);
    when(changing.instant()).thenReturn(NOW, expired ? END : NOW.minusMillis(1));
    prepare();
    stub(success(A));
    assertThatThrownBy(() -> service(changing).changeTenantContext(OLD, SESSION, A))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error ->
                assertThat(error.getErrorCode())
                    .isEqualTo(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED));
    verifySingleAttempt();
  }

  @ParameterizedTest
  @ValueSource(strings = {"user", "family", "context"})
  @DisplayName("成功結果のセッション不整合を防御的に拒否する")
  void rejectsMismatchedResult(String kind) {
    prepare();
    VerifiedRefreshTokenV3 token =
        new VerifiedRefreshTokenV3(
            kind.equals("user") ? 1L : USER,
            kind.equals("family") ? UUID.fromString("550e8400-e29b-41d4-a716-446655440001") : SID,
            NOW,
            END,
            kind.equals("context") ? ACCOUNT : A);
    stub(new TenantContextChangeResult(TenantContextChangeStatus.ROTATED, Optional.of(token)));
    assertFailure(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifySingleAttempt();
  }

  @Test
  @DisplayName("nullのRepository応答を成功と扱わない")
  void rejectsNullResult() {
    prepare();
    stub(null);
    assertFailure(AuthErrorCode.TENANT_CONTEXT_OPERATION_FAILED);
    verifySingleAttempt();
  }

  private RefreshTokenService service(Clock clock) {
    return new RefreshTokenService(
        new RefreshTokenProperties(Duration.ofDays(7)), generator, hasher, repository, clock);
  }

  private void prepare() {
    when(hasher.hash(OLD)).thenReturn(OLD_HASH);
    when(generator.generate()).thenReturn(NEXT);
    when(hasher.hash(NEXT)).thenReturn(NEXT_HASH);
  }

  private void stub(TenantContextChangeResult result) {
    when(repository.changeTenantContext(OLD_HASH, NEXT_HASH, NOW, SESSION, A)).thenReturn(result);
  }

  private static TenantContextChangeResult failure(TenantContextChangeStatus status) {
    return new TenantContextChangeResult(status, Optional.empty());
  }

  private static TenantContextChangeResult success(TenantContext target) {
    return new TenantContextChangeResult(
        TenantContextChangeStatus.ROTATED,
        Optional.of(new VerifiedRefreshTokenV3(USER, SID, NOW, END, target)));
  }

  private RotatedRefreshToken change() {
    return service.changeTenantContext(OLD, SESSION, A);
  }

  private void assertFailure(AuthErrorCode expected) {
    assertThatThrownBy(this::change)
        .isInstanceOfSatisfying(
            BusinessException.class, error -> assertThat(error.getErrorCode()).isEqualTo(expected));
  }

  private void verifySingleAttempt() {
    verify(repository).changeTenantContext(OLD_HASH, NEXT_HASH, NOW, SESSION, A);
    verify(generator).generate();
    verify(hasher).hash(OLD);
    verify(hasher).hash(NEXT);
    verifyNoMoreInteractions(repository, generator, hasher);
  }
}
