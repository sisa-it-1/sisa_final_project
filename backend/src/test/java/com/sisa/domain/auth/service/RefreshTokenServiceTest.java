package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenRepository;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenMetadata;
import com.sisa.global.error.BusinessException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

@ExtendWith(MockitoExtension.class)
@DisplayName("Refresh Token発行サービス単体テスト")
class RefreshTokenServiceTest {

  private static final Long USER_ID = 1L;

  private static final String TOKEN_A = "A".repeat(43);

  private static final String TOKEN_B = "B".repeat(42) + "A";

  private static final String TOKEN_C = "C".repeat(42) + "A";

  private static final String HASH_A = "a".repeat(64);

  private static final String HASH_B = "b".repeat(64);

  private static final String HASH_C = "c".repeat(64);

  private static final Instant NOW = Instant.parse("2026-12-13T07:00:00.123Z");

  private static final Duration TTL = Duration.ofDays(7);

  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  @Mock private RefreshTokenGenerator generator;

  @Mock private RefreshTokenHasher hasher;

  @Mock private RefreshTokenRepository repository;

  private RefreshTokenService service;

  @BeforeEach
  void setUp() {

    service =
        new RefreshTokenService(
            new RefreshTokenProperties(TTL), generator, hasher, repository, CLOCK);
  }

  @Test
  @DisplayName("Redis保存成功後にRefresh Tokenを発行する")
  void issuesRefreshToken() {

    mockSuccessfulSave(TOKEN_A, HASH_A);

    IssuedRefreshToken issued = service.issueRefreshToken(USER_ID);

    assertThat(issued.tokenValue()).isEqualTo(TOKEN_A);

    assertThat(issued.familyId()).isNotNull();

    assertThat(issued.familyId().version()).isEqualTo(4);

    assertThat(issued.issuedAt()).isEqualTo(NOW);

    assertThat(issued.expiresAt()).isEqualTo(NOW.plus(TTL));

    assertThat(issued.expiresInSeconds()).isEqualTo(TTL.toSeconds());

    ArgumentCaptor<RefreshTokenMetadata> captor =
        ArgumentCaptor.forClass(RefreshTokenMetadata.class);

    verify(repository).save(eq(HASH_A), captor.capture());

    RefreshTokenMetadata metadata = captor.getValue();

    assertThat(metadata.userId()).isEqualTo(USER_ID.longValue());

    assertThat(metadata.familyId()).isEqualTo(issued.familyId());

    assertThat(metadata.issuedAt()).isEqualTo(issued.issuedAt());

    assertThat(metadata.expiresAt()).isEqualTo(issued.expiresAt());

    assertThat(metadata.ttl()).isEqualTo(TTL);

    verify(generator).generate();

    verify(hasher).hash(TOKEN_A);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
  @DisplayName("不正な会員IDではTokenを発行しない")
  void rejectsInvalidUserId(Long userId) {

    assertThatThrownBy(() -> service.issueRefreshToken(userId))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("User ID must be a positive integer.");

    verifyNoInteractions(generator, hasher, repository);
  }

  @Test
  @DisplayName("Long型の最大会員IDを許可する")
  void acceptsMaximumUserId() {

    mockSuccessfulSave(TOKEN_A, HASH_A);

    service.issueRefreshToken(Long.MAX_VALUE);

    ArgumentCaptor<RefreshTokenMetadata> captor =
        ArgumentCaptor.forClass(RefreshTokenMetadata.class);

    verify(repository).save(eq(HASH_A), captor.capture());

    assertThat(captor.getValue().userId()).isEqualTo(Long.MAX_VALUE);
  }

  @Test
  @DisplayName("発行ごとに異なるToken Familyを生成する")
  void createsIndependentTokenFamilies() {

    when(generator.generate()).thenReturn(TOKEN_A, TOKEN_B);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(hasher.hash(TOKEN_B)).thenReturn(HASH_B);

    when(repository.save(eq(HASH_A), any(RefreshTokenMetadata.class))).thenReturn(true);

    when(repository.save(eq(HASH_B), any(RefreshTokenMetadata.class))).thenReturn(true);

    IssuedRefreshToken first = service.issueRefreshToken(USER_ID);

    IssuedRefreshToken second = service.issueRefreshToken(USER_ID);

    assertThat(first.familyId()).isNotEqualTo(second.familyId());

    assertThat(first.tokenValue()).isNotEqualTo(second.tokenValue());
  }

  @Test
  @DisplayName("Token衝突時に新しいTokenを生成する")
  void retriesOnTokenCollision() {

    when(generator.generate()).thenReturn(TOKEN_A, TOKEN_B);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(hasher.hash(TOKEN_B)).thenReturn(HASH_B);

    when(repository.save(eq(HASH_A), any(RefreshTokenMetadata.class))).thenReturn(false);

    when(repository.save(eq(HASH_B), any(RefreshTokenMetadata.class))).thenReturn(true);

    IssuedRefreshToken issued = service.issueRefreshToken(USER_ID);

    assertThat(issued.tokenValue()).isEqualTo(TOKEN_B);

    ArgumentCaptor<RefreshTokenMetadata> captor =
        ArgumentCaptor.forClass(RefreshTokenMetadata.class);

    verify(repository).save(eq(HASH_A), captor.capture());

    verify(repository).save(eq(HASH_B), captor.capture());

    List<RefreshTokenMetadata> savedMetadata = captor.getAllValues();

    assertThat(savedMetadata)
        .hasSize(2)
        .allSatisfy(metadata -> assertThat(metadata.familyId()).isEqualTo(issued.familyId()));

    verify(generator, times(2)).generate();

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("3回の衝突後はToken発行に失敗する")
  void rejectsAfterMaximumIssueAttempts() {

    when(generator.generate()).thenReturn(TOKEN_A, TOKEN_B, TOKEN_C);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(hasher.hash(TOKEN_B)).thenReturn(HASH_B);

    when(hasher.hash(TOKEN_C)).thenReturn(HASH_C);

    when(repository.save(any(String.class), any(RefreshTokenMetadata.class))).thenReturn(false);

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(generator, times(3)).generate();

    verify(repository).save(eq(HASH_A), any(RefreshTokenMetadata.class));

    verify(repository).save(eq(HASH_B), any(RefreshTokenMetadata.class));

    verify(repository).save(eq(HASH_C), any(RefreshTokenMetadata.class));

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @MethodSource("redisInfrastructureFailures")
  @DisplayName("Redis通信障害時にToken発行を拒否する")
  void rejectsRedisInfrastructureFailure(RuntimeException exception) {

    when(generator.generate()).thenReturn(TOKEN_A);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(repository.save(eq(HASH_A), any(RefreshTokenMetadata.class))).thenThrow(exception);

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

    verify(generator, times(1)).generate();

    verify(repository).save(eq(HASH_A), any(RefreshTokenMetadata.class));

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @MethodSource("unexpectedFailures")
  @DisplayName("予期しない内部エラー時にToken発行を拒否する")
  void rejectsUnexpectedFailure(RuntimeException exception) {

    when(generator.generate()).thenReturn(TOKEN_A);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(repository.save(eq(HASH_A), any(RefreshTokenMetadata.class))).thenThrow(exception);

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(generator, times(1)).generate();

    verifyNoMoreInteractionsAfterSave();
  }

  @Test
  @DisplayName("乱数生成失敗時はRedisに保存しない")
  void rejectsTokenGenerationFailure() {

    when(generator.generate()).thenThrow(new IllegalStateException("Generation failure."));

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verifyNoInteractions(hasher, repository);
  }

  @Test
  @DisplayName("ハッシュ化失敗時はRedisに保存しない")
  void rejectsHashingFailure() {

    when(generator.generate()).thenReturn(TOKEN_A);

    when(hasher.hash(TOKEN_A)).thenThrow(new IllegalStateException("Hashing failure."));

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("発行処理中に有効期限が切れた場合は失敗する")
  void rejectsTokenExpiredDuringIssuance() {

    Clock delayedClock = mock(Clock.class);

    when(delayedClock.instant()).thenReturn(NOW, NOW.plusSeconds(1));

    RefreshTokenService delayedService =
        new RefreshTokenService(
            new RefreshTokenProperties(Duration.ofSeconds(1)),
            generator,
            hasher,
            repository,
            delayedClock);

    mockSuccessfulSave(TOKEN_A, HASH_A);

    assertThatThrownBy(() -> delayedService.issueRefreshToken(USER_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED));

    verify(repository).save(eq(HASH_A), any(RefreshTokenMetadata.class));

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("設定された短いTTLでTokenを発行する")
  void issuesTokenWithConfiguredTtl() {

    Duration shortTtl = Duration.ofSeconds(1);

    RefreshTokenService shortTtlService =
        new RefreshTokenService(
            new RefreshTokenProperties(shortTtl), generator, hasher, repository, CLOCK);

    mockSuccessfulSave(TOKEN_A, HASH_A);

    IssuedRefreshToken issued = shortTtlService.issueRefreshToken(USER_ID);

    assertThat(issued.expiresAt()).isEqualTo(NOW.plus(shortTtl));

    assertThat(issued.expiresInSeconds()).isEqualTo(1L);

    ArgumentCaptor<RefreshTokenMetadata> captor =
        ArgumentCaptor.forClass(RefreshTokenMetadata.class);

    verify(repository).save(eq(HASH_A), captor.capture());

    assertThat(captor.getValue().ttl()).isEqualTo(shortTtl);
  }

  private void mockSuccessfulSave(String token, String hash) {

    when(generator.generate()).thenReturn(token);

    when(hasher.hash(token)).thenReturn(hash);

    when(repository.save(eq(hash), any(RefreshTokenMetadata.class))).thenReturn(true);
  }

  private void assertIssueFailure(AuthErrorCode expectedErrorCode) {

    assertThatThrownBy(() -> service.issueRefreshToken(USER_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

              assertThat(exception.getMessage())
                  .isEqualTo(expectedErrorCode.getMessage())
                  .doesNotContain(TOKEN_A, HASH_A);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString()).doesNotContain(TOKEN_A, HASH_A);
            });
  }

  private void verifyNoMoreInteractionsAfterSave() {

    verify(repository).save(eq(HASH_A), any(RefreshTokenMetadata.class));

    verifyNoMoreInteractions(repository);
  }

  private static Stream<RuntimeException> redisInfrastructureFailures() {

    return Stream.of(
        new RedisConnectionFailureException("Redis unavailable. " + TOKEN_A),
        new QueryTimeoutException("Redis timeout. " + TOKEN_A),
        new RedisSystemException("Connection reset.", new SocketException("Connection reset.")),
        new RedisSystemException("Socket timeout.", new SocketTimeoutException()),
        new RedisSystemException("Channel closed.", new ClosedChannelException()),
        new RedisSystemException(
            "Connection failure.", new RedisConnectionFailureException("Redis unavailable.")),
        new RedisSystemException("Query timeout.", new QueryTimeoutException("Redis timeout.")));
  }

  private static Stream<RuntimeException> unexpectedFailures() {

    return Stream.of(
        new IllegalStateException("Invalid metadata. " + TOKEN_A),
        new IllegalArgumentException("Invalid operation. " + HASH_A),
        new RedisSystemException(
            "Redis command failed.", new IllegalStateException("Invalid Redis data.")));
  }
}
