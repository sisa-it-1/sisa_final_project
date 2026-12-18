package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.RefreshTokenProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.repository.RefreshTokenV3Repository;
import com.sisa.domain.auth.token.RefreshTokenGenerator;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.TenantContext;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

@ExtendWith(MockitoExtension.class)
@DisplayName("Refresh Token検証・失効サービス単体テスト")
class RefreshTokenServiceValidationTest {

  private static final long USER_ID = 1L;

  private static final String TOKEN_VALUE = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8";

  private static final String TOKEN_HASH = "a".repeat(64);

  private static final UUID FAMILY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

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
  @DisplayName("正常なRefresh Tokenを検証する")
  void verifiesValidRefreshToken() {

    VerifiedRefreshTokenV3 metadata =
        createMetadata(USER_ID, NOW.minusSeconds(60), NOW.plusSeconds(600));

    mockLookup(Optional.of(metadata));

    VerifiedRefreshTokenV3 verified = service.verifyRefreshToken(TOKEN_VALUE);

    assertThat(verified.userId()).isEqualTo(USER_ID);

    assertThat(verified.familyId()).isEqualTo(FAMILY_ID);

    assertThat(verified.issuedAt()).isEqualTo(metadata.issuedAt());

    assertThat(verified.expiresAt()).isEqualTo(metadata.expiresAt());

    assertThat(verified.toString()).doesNotContain(TOKEN_VALUE, TOKEN_HASH);

    verify(hasher).hash(TOKEN_VALUE);

    verify(repository).findActive(TOKEN_HASH, NOW);

    verifyNoMoreInteractions(repository);

    verifyNoInteractions(generator);
  }

  @Test
  @DisplayName("Long型の最大会員IDを取得できる")
  void verifiesMaximumUserId() {

    VerifiedRefreshTokenV3 metadata =
        createMetadata(Long.MAX_VALUE, NOW.minusSeconds(60), NOW.plusSeconds(600));

    mockLookup(Optional.of(metadata));

    VerifiedRefreshTokenV3 verified = service.verifyRefreshToken(TOKEN_VALUE);

    assertThat(verified.userId()).isEqualTo(Long.MAX_VALUE);
  }

  @Test
  @DisplayName("存在しないRefresh Tokenを拒否する")
  void rejectsMissingRefreshToken() {

    mockLookup(Optional.empty());

    assertFailure(
        () -> service.verifyRefreshToken(TOKEN_VALUE), AuthErrorCode.REFRESH_TOKEN_INVALID);

    verify(repository).findActive(TOKEN_HASH, NOW);

    verifyNoMoreInteractions(repository);

    verifyNoInteractions(generator);
  }

  @ParameterizedTest
  @CsvSource({
    "0, 1000, true",
    "-999, 1, true",
    "-1000, 0, false",
    "-1001, -1, false",
    "1, 1001, false"
  })
  @DisplayName("発行日時および有効期限の境界値を検証する")
  void validatesTimestampBoundaries(
      long issuedOffsetMillis, long expiresOffsetMillis, boolean expectedValid) {

    VerifiedRefreshTokenV3 metadata =
        createMetadata(
            USER_ID, NOW.plusMillis(issuedOffsetMillis), NOW.plusMillis(expiresOffsetMillis));

    mockLookup(Optional.of(metadata));

    if (expectedValid) {

      VerifiedRefreshTokenV3 verified = service.verifyRefreshToken(TOKEN_VALUE);

      assertThat(verified.userId()).isEqualTo(USER_ID);

      assertThat(verified.expiresAt()).isEqualTo(metadata.expiresAt());

    } else {

      assertFailure(
          () -> service.verifyRefreshToken(TOKEN_VALUE), AuthErrorCode.REFRESH_TOKEN_INVALID);
    }

    verify(repository).findActive(TOKEN_HASH, NOW);

    verifyNoMoreInteractions(repository);

    verifyNoInteractions(generator);
  }

  @ParameterizedTest
  @MethodSource("invalidTokens")
  @DisplayName("不正なToken形式ではRedisにアクセスしない")
  void rejectsInvalidTokenFormat(String tokenValue) {

    assertFailure(
        () -> service.verifyRefreshToken(tokenValue), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertFailure(
        () -> service.revokeRefreshToken(tokenValue), AuthErrorCode.REFRESH_TOKEN_INVALID);

    verifyNoInteractions(generator, hasher, repository);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("Refresh TokenのFamilyを失効させる")
  void revokesRefreshToken(boolean revoked) {

    when(hasher.hash(TOKEN_VALUE)).thenReturn(TOKEN_HASH);

    when(repository.revokeFamily(TOKEN_HASH, NOW)).thenReturn(revoked);

    assertThat(service.revokeRefreshToken(TOKEN_VALUE)).isEqualTo(revoked);

    verify(hasher).hash(TOKEN_VALUE);

    verify(repository).revokeFamily(TOKEN_HASH, NOW);

    verifyNoMoreInteractions(repository);

    verifyNoInteractions(generator);
  }

  @ParameterizedTest
  @MethodSource("operationFailures")
  @DisplayName("Token検証時の障害を適切に分類する")
  void handlesVerificationFailure(RuntimeException exception, AuthErrorCode expectedErrorCode) {

    when(hasher.hash(TOKEN_VALUE)).thenReturn(TOKEN_HASH);

    when(repository.findActive(TOKEN_HASH, NOW)).thenThrow(exception);

    assertFailure(() -> service.verifyRefreshToken(TOKEN_VALUE), expectedErrorCode);

    verify(hasher).hash(TOKEN_VALUE);

    verify(repository).findActive(TOKEN_HASH, NOW);

    verifyNoMoreInteractions(repository);

    verifyNoInteractions(generator);
  }

  @ParameterizedTest
  @MethodSource("operationFailures")
  @DisplayName("Token失効時の障害を適切に分類する")
  void handlesRevocationFailure(RuntimeException exception, AuthErrorCode expectedErrorCode) {

    when(hasher.hash(TOKEN_VALUE)).thenReturn(TOKEN_HASH);

    when(repository.revokeFamily(TOKEN_HASH, NOW)).thenThrow(exception);

    assertFailure(() -> service.revokeRefreshToken(TOKEN_VALUE), expectedErrorCode);

    verify(hasher).hash(TOKEN_VALUE);

    verify(repository).revokeFamily(TOKEN_HASH, NOW);

    verifyNoMoreInteractions(repository);

    verifyNoInteractions(generator);
  }

  @Test
  @DisplayName("ハッシュ化失敗時はRedisにアクセスしない")
  void handlesHashingFailure() {

    when(hasher.hash(TOKEN_VALUE))
        .thenThrow(new IllegalStateException("Hashing failure. " + TOKEN_VALUE));

    assertFailure(
        () -> service.verifyRefreshToken(TOKEN_VALUE),
        AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    assertFailure(
        () -> service.revokeRefreshToken(TOKEN_VALUE),
        AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED);

    verify(hasher, times(2)).hash(TOKEN_VALUE);

    verifyNoInteractions(generator, repository);
  }

  private void mockLookup(Optional<VerifiedRefreshTokenV3> metadata) {

    when(hasher.hash(TOKEN_VALUE)).thenReturn(TOKEN_HASH);

    when(repository.findActive(TOKEN_HASH, NOW)).thenReturn(metadata);
  }

  private static VerifiedRefreshTokenV3 createMetadata(
      long userId, Instant issuedAt, Instant expiresAt) {

    return new VerifiedRefreshTokenV3(
        userId, FAMILY_ID, issuedAt, expiresAt, TenantContext.account());
  }

  private static void assertFailure(ThrowingCallable action, AuthErrorCode expectedErrorCode) {

    assertThatThrownBy(action)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(expectedErrorCode);

              assertThat(exception.getMessage())
                  .isEqualTo(expectedErrorCode.getMessage())
                  .doesNotContain(TOKEN_VALUE, TOKEN_HASH);

              assertThat(exception.getCause()).isNull();

              assertThat(exception.toString()).doesNotContain(TOKEN_VALUE, TOKEN_HASH);
            });
  }

  private static Stream<String> invalidTokens() {

    return Stream.of(
        null,
        "",
        " ",
        "A".repeat(42),
        "A".repeat(44),
        TOKEN_VALUE + "=",
        "+" + TOKEN_VALUE.substring(1),
        "/" + TOKEN_VALUE.substring(1),
        TOKEN_VALUE.substring(0, 42) + "9",
        "header.payload.signature");
  }

  private static Stream<Arguments> operationFailures() {

    return Stream.of(
        Arguments.of(
            new RedisConnectionFailureException("Connection failed. " + TOKEN_VALUE),
            AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE),
        Arguments.of(
            new QueryTimeoutException("Query timeout. " + TOKEN_HASH),
            AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException("Connection reset.", new SocketException("Connection reset.")),
            AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException("Socket timeout.", new SocketTimeoutException()),
            AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException("Channel closed.", new ClosedChannelException()),
            AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException(
                "Connection failure.", new RedisConnectionFailureException("Redis unavailable.")),
            AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException("Query timeout.", new QueryTimeoutException("Redis timeout.")),
            AuthErrorCode.REFRESH_TOKEN_UNAVAILABLE),
        Arguments.of(
            new IllegalStateException("Invalid metadata. " + TOKEN_VALUE),
            AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED),
        Arguments.of(
            new RedisSystemException(
                "Redis command failed.",
                new IllegalStateException("Invalid Redis data. " + TOKEN_HASH)),
            AuthErrorCode.REFRESH_TOKEN_OPERATION_FAILED));
  }
}
