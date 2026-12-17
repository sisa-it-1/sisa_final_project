package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.GoogleAuthProperties;
import com.sisa.domain.auth.config.GoogleChallengeProperties;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleChallenge;
import com.sisa.domain.auth.google.GoogleChallengeCookie;
import com.sisa.domain.auth.google.GoogleChallengePurpose;
import com.sisa.domain.auth.google.GoogleChallengeSecrets;
import com.sisa.domain.auth.repository.GoogleChallengeRepository;
import com.sisa.global.error.BusinessException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.ResponseCookie;

@DisplayName("Google Challenge Service単体テスト")
class GoogleChallengeServiceTest {

  private static final Duration TTL = Duration.ofMinutes(5);

  private static final Duration TIMEOUT = Duration.ofSeconds(3);

  private static final String CLIENT_ID = "123-example.apps.googleusercontent.com";

  private static final String CHALLENGE_ID = "A".repeat(43);

  private static final String NONCE = "B".repeat(42) + "A";

  private static final String CHALLENGE_HASH = "a".repeat(64);

  private static final String NONCE_HASH = "b".repeat(64);

  private GoogleChallengeSecrets secrets;

  private GoogleChallengeCookie cookies;

  private GoogleChallengeRepository repository;

  private GoogleChallengeService service;

  @BeforeEach
  void setUp() {

    secrets = mock(GoogleChallengeSecrets.class);

    cookies = mock(GoogleChallengeCookie.class);

    repository = mock(GoogleChallengeRepository.class);

    service = createService(true);
  }

  @Test
  @DisplayName("独立した秘密値を生成しハッシュのみをRedisに保存する")
  void issuesChallenge() {

    ResponseCookie cookie = prepareIssue();

    when(repository.save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL))
        .thenReturn(true);

    GoogleChallenge result = service.issue();

    assertThat(result.nonce()).isEqualTo(NONCE);

    assertThat(result.expiresIn()).isEqualTo(300L);

    assertThat(result.cookie()).isSameAs(cookie);

    assertThat(result.toString())
        .isEqualTo("GoogleChallenge[REDACTED]")
        .doesNotContain(CHALLENGE_ID, NONCE);

    InOrder order = inOrder(secrets, cookies, repository);

    order.verify(secrets, times(2)).generate();

    order.verify(secrets).hash(CHALLENGE_ID);

    order.verify(secrets).hash(NONCE);

    order.verify(cookies).create(CHALLENGE_ID);

    order.verify(repository).save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL);

    verifyNoMoreInteractions(secrets, cookies, repository);
  }

  @Test
  @DisplayName("Google認証が無効の場合はChallengeを発行しない")
  void rejectsIssueWhenDisabled() {

    GoogleChallengeService disabled = createService(false);

    assertThatThrownBy(disabled::issue)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertError(exception, AuthErrorCode.GOOGLE_AUTH_DISABLED));

    verifyNoInteractions(secrets, cookies, repository);
  }

  @Test
  @DisplayName("Google認証が無効の場合はChallengeを消費しない")
  void rejectsConsumeWhenDisabled() {

    GoogleChallengeService disabled = createService(false);

    assertThatThrownBy(() -> disabled.consume(CHALLENGE_ID, NONCE))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertError(exception, AuthErrorCode.GOOGLE_AUTH_DISABLED));

    verifyNoInteractions(secrets, cookies, repository);
  }

  @ParameterizedTest
  @MethodSource("invalidSecrets")
  @DisplayName("不正なChallenge IDまたはNonceをRedisアクセス前に拒否する")
  void rejectsInvalidSecrets(String challengeId, String nonce) {

    assertThatThrownBy(() -> service.consume(challengeId, nonce))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertError(exception, AuthErrorCode.GOOGLE_CHALLENGE_INVALID));

    verifyNoInteractions(secrets, cookies, repository);
  }

  @Test
  @DisplayName("正しいハッシュとLOGIN用途でChallengeを消費する")
  void consumesChallenge() {

    prepareConsume();

    when(repository.consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN))
        .thenReturn(true);

    service.consume(CHALLENGE_ID, NONCE);

    verify(secrets).hash(CHALLENGE_ID);

    verify(secrets).hash(NONCE);

    verify(repository).consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN);

    verifyNoInteractions(cookies);

    verifyNoMoreInteractions(secrets, repository);
  }

  @Test
  @DisplayName("消費済みまたは不一致のChallengeを再利用できない")
  void rejectsReplay() {

    prepareConsume();

    when(repository.consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN))
        .thenReturn(true, false);

    service.consume(CHALLENGE_ID, NONCE);

    assertThatThrownBy(() -> service.consume(CHALLENGE_ID, NONCE))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertError(exception, AuthErrorCode.GOOGLE_CHALLENGE_INVALID));

    verify(repository, times(2)).consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN);

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("Challenge IDの衝突時は再試行せず発行を中止する")
  void rejectsCollision() {

    prepareIssue();

    when(repository.save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL))
        .thenReturn(false);

    assertThatThrownBy(service::issue)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertError(exception, AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED));

    verify(secrets, times(2)).generate();

    verify(repository).save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @MethodSource("storageFailures")
  @DisplayName("発行時のRedis障害と内部障害を区別し再試行しない")
  void rejectsIssueOnFailure(RuntimeException failure, AuthErrorCode expected) {

    prepareIssue();

    when(repository.save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL))
        .thenThrow(failure);

    assertThatThrownBy(service::issue)
        .isInstanceOfSatisfying(
            BusinessException.class, exception -> assertError(exception, expected));

    verify(repository).save(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN, TTL);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @MethodSource("storageFailures")
  @DisplayName("消費時のRedis障害と内部障害を区別し再試行しない")
  void rejectsConsumeOnFailure(RuntimeException failure, AuthErrorCode expected) {

    prepareConsume();

    when(repository.consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN))
        .thenThrow(failure);

    assertThatThrownBy(() -> service.consume(CHALLENGE_ID, NONCE))
        .isInstanceOfSatisfying(
            BusinessException.class, exception -> assertError(exception, expected));

    verify(repository).consume(CHALLENGE_HASH, NONCE_HASH, GoogleChallengePurpose.LOGIN);

    verifyNoMoreInteractions(repository);

    verifyNoInteractions(cookies);
  }

  @Test
  @DisplayName("秘密値の生成に失敗した場合はRedisへ保存しない")
  void rejectsGenerationFailure() {

    when(secrets.generate()).thenThrow(new IllegalStateException("Simulated generation failure."));

    assertThatThrownBy(service::issue)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertError(exception, AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED));

    verify(secrets).generate();

    verifyNoInteractions(cookies, repository);
  }

  @Test
  @DisplayName("Cookie生成に失敗した場合はRedisへ保存しない")
  void rejectsCookieFailure() {

    when(secrets.generate()).thenReturn(CHALLENGE_ID, NONCE);

    prepareConsume();

    when(cookies.create(CHALLENGE_ID))
        .thenThrow(new IllegalStateException("Simulated cookie creation failure."));

    assertThatThrownBy(service::issue)
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertError(exception, AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED));

    verify(cookies).create(CHALLENGE_ID);

    verifyNoInteractions(repository);
  }

  private GoogleChallengeService createService(boolean enabled) {

    return new GoogleChallengeService(
        new GoogleAuthProperties(enabled, CLIENT_ID, TIMEOUT, TIMEOUT),
        new GoogleChallengeProperties(TTL),
        secrets,
        cookies,
        repository);
  }

  private ResponseCookie prepareIssue() {

    when(secrets.generate()).thenReturn(CHALLENGE_ID, NONCE);

    prepareConsume();

    ResponseCookie cookie =
        ResponseCookie.from("google_auth_challenge", CHALLENGE_ID)
            .httpOnly(true)
            .secure(true)
            .sameSite("Lax")
            .path("/api/auth/google")
            .maxAge(TTL)
            .build();

    when(cookies.create(CHALLENGE_ID)).thenReturn(cookie);

    return cookie;
  }

  private void prepareConsume() {

    when(secrets.hash(CHALLENGE_ID)).thenReturn(CHALLENGE_HASH);

    when(secrets.hash(NONCE)).thenReturn(NONCE_HASH);
  }

  private static Stream<Arguments> invalidSecrets() {

    String nonCanonical = "A".repeat(42) + "B";

    return Stream.of(
        Arguments.of(null, NONCE),
        Arguments.of("invalid", NONCE),
        Arguments.of(nonCanonical, NONCE),
        Arguments.of(CHALLENGE_ID, null),
        Arguments.of(CHALLENGE_ID, "invalid"),
        Arguments.of(CHALLENGE_ID, nonCanonical));
  }

  private static Stream<Arguments> storageFailures() {

    return Stream.of(
        Arguments.of(
            new RedisConnectionFailureException("Simulated connection failure."),
            AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE),
        Arguments.of(
            new QueryTimeoutException("Simulated timeout."), AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException("Simulated socket failure.", new SocketException()),
            AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException("Simulated socket timeout.", new SocketTimeoutException()),
            AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException("Simulated closed channel.", new ClosedChannelException()),
            AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException(
                "Simulated nested connection failure.",
                new RedisConnectionFailureException("Connection failed.")),
            AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException(
                "Simulated nested timeout.", new QueryTimeoutException("Timeout.")),
            AuthErrorCode.GOOGLE_AUTH_UNAVAILABLE),
        Arguments.of(
            new RedisSystemException(
                "Simulated invalid Redis data.", new IllegalArgumentException("Invalid data.")),
            AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED),
        Arguments.of(
            new IllegalStateException("Simulated unexpected result."),
            AuthErrorCode.GOOGLE_AUTH_OPERATION_FAILED));
  }

  private static void assertError(BusinessException exception, AuthErrorCode expected) {

    assertThat(exception.getErrorCode()).isEqualTo(expected);

    assertThat(exception.getCause()).isNull();

    assertThat(exception.toString())
        .doesNotContain(CHALLENGE_ID, NONCE, CHALLENGE_HASH, NONCE_HASH);
  }
}
