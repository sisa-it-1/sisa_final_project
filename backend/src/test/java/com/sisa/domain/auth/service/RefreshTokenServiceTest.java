package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenInitialSaveStatus;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.token.IssuedRefreshToken;
import com.sisa.domain.auth.token.RefreshTokenFamilyStatus;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.RefreshTokenRecord;
import com.sisa.domain.auth.token.RefreshTokenState;
import com.sisa.domain.auth.token.RefreshTokenV3FamilyMetadata;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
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

  @Mock private RefreshTokenV3Repository repository;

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

    ArgumentCaptor<RefreshTokenV3FamilyMetadata> familyCaptor =
        ArgumentCaptor.forClass(RefreshTokenV3FamilyMetadata.class);

    ArgumentCaptor<RefreshTokenRecord> tokenCaptor =
        ArgumentCaptor.forClass(RefreshTokenRecord.class);

    verify(repository).saveInitial(familyCaptor.capture(), tokenCaptor.capture());

    RefreshTokenV3FamilyMetadata family = familyCaptor.getValue();

    RefreshTokenRecord token = tokenCaptor.getValue();

    assertThat(family.userId()).isEqualTo(USER_ID.longValue());

    assertThat(family.familyId()).isEqualTo(issued.familyId());

    assertThat(family.status()).isEqualTo(RefreshTokenFamilyStatus.ACTIVE);

    assertThat(family.currentTokenHash()).isEqualTo(HASH_A);

    assertThat(family.createdAt()).isEqualTo(issued.issuedAt());

    assertThat(family.expiresAt()).isEqualTo(issued.expiresAt());

    assertThat(family.ttl()).isEqualTo(TTL);

    assertThat(family.tenantContext()).isEqualTo(TenantContext.account());

    assertThat(token.familyId()).isEqualTo(family.familyId());

    assertThat(token.state()).isEqualTo(RefreshTokenState.ACTIVE);

    assertThat(token.issuedAt()).isEqualTo(family.createdAt());

    assertThat(token.expiresAt()).isEqualTo(family.expiresAt());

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

    ArgumentCaptor<RefreshTokenV3FamilyMetadata> captor =
        ArgumentCaptor.forClass(RefreshTokenV3FamilyMetadata.class);

    verify(repository).saveInitial(captor.capture(), any(RefreshTokenRecord.class));

    assertThat(captor.getValue().userId()).isEqualTo(Long.MAX_VALUE);
  }

  @Test
  @DisplayName("発行ごとに異なるToken Familyを生成する")
  void createsIndependentTokenFamilies() {

    when(generator.generate()).thenReturn(TOKEN_A, TOKEN_B);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(hasher.hash(TOKEN_B)).thenReturn(HASH_B);

    when(repository.saveInitial(
            any(RefreshTokenV3FamilyMetadata.class), any(RefreshTokenRecord.class)))
        .thenReturn(RefreshTokenInitialSaveStatus.SAVED);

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

    when(repository.saveInitial(
            any(RefreshTokenV3FamilyMetadata.class), any(RefreshTokenRecord.class)))
        .thenReturn(
            RefreshTokenInitialSaveStatus.TOKEN_COLLISION, RefreshTokenInitialSaveStatus.SAVED);

    IssuedRefreshToken issued = service.issueRefreshToken(USER_ID);

    assertThat(issued.tokenValue()).isEqualTo(TOKEN_B);

    ArgumentCaptor<RefreshTokenV3FamilyMetadata> captor =
        ArgumentCaptor.forClass(RefreshTokenV3FamilyMetadata.class);

    verify(repository, times(2)).saveInitial(captor.capture(), any(RefreshTokenRecord.class));

    List<RefreshTokenV3FamilyMetadata> savedMetadata = captor.getAllValues();

    assertThat(savedMetadata)
        .extracting(RefreshTokenV3FamilyMetadata::currentTokenHash)
        .containsExactly(HASH_A, HASH_B);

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

    when(repository.saveInitial(
            any(RefreshTokenV3FamilyMetadata.class), any(RefreshTokenRecord.class)))
        .thenReturn(RefreshTokenInitialSaveStatus.TOKEN_COLLISION);

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(generator, times(3)).generate();

    verifySaveForHash(HASH_A);
    verifySaveForHash(HASH_B);
    verifySaveForHash(HASH_C);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @MethodSource("redisInfrastructureFailures")
  @DisplayName("Redis通信障害時にToken発行を拒否する")
  void rejectsRedisInfrastructureFailure(RuntimeException exception) {

    when(generator.generate()).thenReturn(TOKEN_A);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(repository.saveInitial(
            any(RefreshTokenV3FamilyMetadata.class), any(RefreshTokenRecord.class)))
        .thenThrow(exception);

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE);

    verify(generator, times(1)).generate();

    verifySaveForHash(HASH_A);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @MethodSource("unexpectedFailures")
  @DisplayName("予期しない内部エラー時にToken発行を拒否する")
  void rejectsUnexpectedFailure(RuntimeException exception) {

    when(generator.generate()).thenReturn(TOKEN_A);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(repository.saveInitial(
            any(RefreshTokenV3FamilyMetadata.class), any(RefreshTokenRecord.class)))
        .thenThrow(exception);

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(generator, times(1)).generate();

    verifySaveForHash(HASH_A);

    verifyNoMoreInteractions(repository);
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

    verifySaveForHash(HASH_A);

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

    ArgumentCaptor<RefreshTokenV3FamilyMetadata> captor =
        ArgumentCaptor.forClass(RefreshTokenV3FamilyMetadata.class);

    verify(repository).saveInitial(captor.capture(), any(RefreshTokenRecord.class));

    assertThat(captor.getValue().ttl()).isEqualTo(shortTtl);
  }

  @Test
  @DisplayName("発行日時をミリ秒単位に正規化する")
  void normalizesIssuanceTime() {

    Clock highPrecisionClock = Clock.fixed(NOW.plusNanos(123456), ZoneOffset.UTC);

    RefreshTokenService preciseService =
        new RefreshTokenService(
            new RefreshTokenProperties(TTL), generator, hasher, repository, highPrecisionClock);

    mockSuccessfulSave(TOKEN_A, HASH_A);

    IssuedRefreshToken issued = preciseService.issueRefreshToken(USER_ID);

    assertThat(issued.issuedAt()).isEqualTo(NOW);

    assertThat(issued.expiresAt()).isEqualTo(NOW.plus(TTL));
  }

  @Test
  @DisplayName("Family ID衝突時は新しいFamily IDを生成する")
  void retriesFamilyCollision() {

    when(generator.generate()).thenReturn(TOKEN_A, TOKEN_B);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(hasher.hash(TOKEN_B)).thenReturn(HASH_B);

    when(repository.saveInitial(
            any(RefreshTokenV3FamilyMetadata.class), any(RefreshTokenRecord.class)))
        .thenReturn(
            RefreshTokenInitialSaveStatus.FAMILY_COLLISION, RefreshTokenInitialSaveStatus.SAVED);

    IssuedRefreshToken issued = service.issueRefreshToken(USER_ID);

    ArgumentCaptor<RefreshTokenV3FamilyMetadata> captor =
        ArgumentCaptor.forClass(RefreshTokenV3FamilyMetadata.class);

    verify(repository, times(2)).saveInitial(captor.capture(), any(RefreshTokenRecord.class));

    assertThat(captor.getAllValues().get(0).familyId()).isNotEqualTo(issued.familyId());

    assertThat(captor.getAllValues().get(1).familyId()).isEqualTo(issued.familyId());

    assertThat(captor.getAllValues())
        .extracting(RefreshTokenV3FamilyMetadata::currentTokenHash)
        .containsExactly(HASH_A, HASH_B);
  }

  @Test
  @DisplayName("期限切れの発行結果を再試行しない")
  void doesNotRetryExpiredIssue() {

    when(generator.generate()).thenReturn(TOKEN_A);

    when(hasher.hash(TOKEN_A)).thenReturn(HASH_A);

    when(repository.saveInitial(
            any(RefreshTokenV3FamilyMetadata.class), any(RefreshTokenRecord.class)))
        .thenReturn(RefreshTokenInitialSaveStatus.EXPIRED);

    assertIssueFailure(AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(generator).generate();

    verifySaveForHash(HASH_A);

    verifyNoMoreInteractions(repository);
  }

  private void mockSuccessfulSave(String token, String hash) {

    when(generator.generate()).thenReturn(token);

    when(hasher.hash(token)).thenReturn(hash);

    when(repository.saveInitial(
            argThat(family -> family != null && hash.equals(family.currentTokenHash())),
            any(RefreshTokenRecord.class)))
        .thenReturn(RefreshTokenInitialSaveStatus.SAVED);
  }

  private void verifySaveForHash(String hash) {

    verify(repository)
        .saveInitial(
            argThat(family -> family != null && hash.equals(family.currentTokenHash())),
            any(RefreshTokenRecord.class));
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
