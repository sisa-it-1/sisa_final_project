package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sisa.domain.auth.config.AuthRateLimitProperties;
import com.sisa.domain.auth.config.AuthRateLimitProperties.EndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.IpOnlyEndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitIdentifierHasher;
import com.sisa.domain.auth.ratelimit.RateLimitResult;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import com.sisa.domain.auth.repository.AuthRateLimitRepository;
import com.sisa.global.error.BusinessException;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

@ExtendWith(MockitoExtension.class)
@DisplayName("認証API Rate Limitingサービス単体テスト")
class AuthRateLimitServiceTest {

  private static final String SECRET = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";

  private static final String IP = "192.0.2.10";

  private static final String EMAIL = "user@example.com";

  private static final EndpointPolicy SIGNUP_POLICY =
      new EndpointPolicy(
          new LimitPolicy(10, Duration.ofMinutes(1)), new LimitPolicy(5, Duration.ofMinutes(10)));

  private static final EndpointPolicy VERIFY_EMAIL_POLICY =
      new EndpointPolicy(
          new LimitPolicy(30, Duration.ofMinutes(1)), new LimitPolicy(10, Duration.ofMinutes(10)));

  private static final EndpointPolicy RESEND_POLICY =
      new EndpointPolicy(
          new LimitPolicy(20, Duration.ofMinutes(1)), new LimitPolicy(5, Duration.ofMinutes(10)));

  private static final EndpointPolicy LOGIN_POLICY =
      new EndpointPolicy(
          new LimitPolicy(30, Duration.ofMinutes(1)), new LimitPolicy(5, Duration.ofMinutes(5)));

  private static final IpOnlyEndpointPolicy REFRESH_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(60, Duration.ofMinutes(1)));

  private static final IpOnlyEndpointPolicy TENANT_CONTEXT_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(33, Duration.ofSeconds(57)));

  private static final IpOnlyEndpointPolicy LOGOUT_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(61, Duration.ofSeconds(45)));

  private static final IpOnlyEndpointPolicy GOOGLE_CHALLENGE_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(31, Duration.ofSeconds(50)));

  private static final IpOnlyEndpointPolicy GOOGLE_LOGIN_POLICY =
      new IpOnlyEndpointPolicy(new LimitPolicy(32, Duration.ofSeconds(55)));

  @Mock private AuthRateLimitRepository repository;

  private RateLimitIdentifierHasher hasher;

  private AuthRateLimitService service;

  @BeforeEach
  void setUp() {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET,
            List.of(),
            SIGNUP_POLICY,
            VERIFY_EMAIL_POLICY,
            RESEND_POLICY,
            LOGIN_POLICY,
            GOOGLE_CHALLENGE_POLICY,
            GOOGLE_LOGIN_POLICY,
            REFRESH_POLICY,
            LOGOUT_POLICY,
            TENANT_CONTEXT_POLICY);

    hasher = new RateLimitIdentifierHasher(properties);

    service = new AuthRateLimitService(properties, hasher, repository);
  }

  @Test
  @DisplayName("会員登録APIにIP単位の制限を適用する")
  void appliesSignupIpPolicy() {

    String hash = hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, IP);

    when(repository.consume(
            AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, hash, SIGNUP_POLICY.ip()))
        .thenReturn(RateLimitResult.permitted());

    service.checkIp(AuthRateLimitEndpoint.SIGNUP, IP);

    verify(repository)
        .consume(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, hash, SIGNUP_POLICY.ip());
  }

  @Test
  @DisplayName("メールアドレスを正規化して制限を適用する")
  void normalizesEmail() {

    String hash = hasher.hash(AuthRateLimitEndpoint.VERIFY_EMAIL, RateLimitScope.EMAIL, EMAIL);

    when(repository.consume(
            AuthRateLimitEndpoint.VERIFY_EMAIL,
            RateLimitScope.EMAIL,
            hash,
            VERIFY_EMAIL_POLICY.email()))
        .thenReturn(RateLimitResult.permitted());

    service.checkEmail(AuthRateLimitEndpoint.VERIFY_EMAIL, " USER@EXAMPLE.COM ");

    verify(repository)
        .consume(
            AuthRateLimitEndpoint.VERIFY_EMAIL,
            RateLimitScope.EMAIL,
            hash,
            VERIFY_EMAIL_POLICY.email());
  }

  @Test
  @DisplayName("認証コード再発行APIの制限設定を使用する")
  void appliesResendPolicy() {

    when(repository.consume(
            eq(AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE),
            eq(RateLimitScope.IP),
            anyString(),
            eq(RESEND_POLICY.ip())))
        .thenReturn(RateLimitResult.permitted());

    service.checkIp(AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE, IP);

    verify(repository)
        .consume(
            eq(AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE),
            eq(RateLimitScope.IP),
            anyString(),
            eq(RESEND_POLICY.ip()));
  }

  @Test
  @DisplayName("制限超過時にRetry-After付きの例外を送出する")
  void throwsRateLimitExceededException() {

    when(repository.consume(any(), any(), anyString(), any()))
        .thenReturn(RateLimitResult.rejected(45001));

    assertThatThrownBy(() -> service.checkIp(AuthRateLimitEndpoint.SIGNUP, IP))
        .isInstanceOfSatisfying(
            AuthRateLimitExceededException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.RATE_LIMIT_EXCEEDED);

              assertThat(exception.getRetryAfterSeconds()).isEqualTo(46);
            });
  }

  @Test
  @DisplayName("Redis接続障害時に認証処理を許可しない")
  void rejectsOnRedisConnectionFailure() {

    when(repository.consume(any(), any(), anyString(), any()))
        .thenThrow(new RedisConnectionFailureException("Redis unavailable"));

    assertThatThrownBy(() -> service.checkIp(AuthRateLimitEndpoint.SIGNUP, IP))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.RATE_LIMIT_UNAVAILABLE));

    verify(repository)
        .consume(
            eq(AuthRateLimitEndpoint.SIGNUP),
            eq(RateLimitScope.IP),
            anyString(),
            eq(SIGNUP_POLICY.ip()));

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("Redisタイムアウト時に認証処理を許可しない")
  void rejectsOnRedisTimeout() {

    when(repository.consume(any(), any(), anyString(), any()))
        .thenThrow(new QueryTimeoutException("Redis timeout"));

    assertThatThrownBy(() -> service.checkEmail(AuthRateLimitEndpoint.VERIFY_EMAIL, EMAIL))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.RATE_LIMIT_UNAVAILABLE));

    verify(repository)
        .consume(
            eq(AuthRateLimitEndpoint.VERIFY_EMAIL),
            eq(RateLimitScope.EMAIL),
            anyString(),
            eq(VERIFY_EMAIL_POLICY.email()));

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("空白のメールアドレスではRedisにアクセスしない")
  void rejectsBlankEmail() {

    assertThatThrownBy(() -> service.checkEmail(AuthRateLimitEndpoint.SIGNUP, " "))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("APIおよび制限種別ごとに異なるHMACを生成する")
  void separatesIdentifierHashes() {

    String signupEmailHash = hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL);

    String verificationEmailHash =
        hasher.hash(AuthRateLimitEndpoint.VERIFY_EMAIL, RateLimitScope.EMAIL, EMAIL);

    String signupIpHash = hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, EMAIL);

    assertThat(signupEmailHash)
        .matches("[0-9a-f]{64}")
        .isNotEqualTo(verificationEmailHash)
        .isNotEqualTo(signupIpHash);

    assertThat(hasher.hash(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, EMAIL))
        .isEqualTo(signupEmailHash);
  }

  private static Stream<Arguments> allRateLimitPolicies() {

    return Stream.of(
        Arguments.of(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, SIGNUP_POLICY.ip()),
        Arguments.of(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, SIGNUP_POLICY.email()),
        Arguments.of(
            AuthRateLimitEndpoint.VERIFY_EMAIL, RateLimitScope.IP, VERIFY_EMAIL_POLICY.ip()),
        Arguments.of(
            AuthRateLimitEndpoint.VERIFY_EMAIL, RateLimitScope.EMAIL, VERIFY_EMAIL_POLICY.email()),
        Arguments.of(
            AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE, RateLimitScope.IP, RESEND_POLICY.ip()),
        Arguments.of(
            AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE,
            RateLimitScope.EMAIL,
            RESEND_POLICY.email()),
        Arguments.of(AuthRateLimitEndpoint.LOGIN, RateLimitScope.IP, LOGIN_POLICY.ip()),
        Arguments.of(AuthRateLimitEndpoint.LOGIN, RateLimitScope.EMAIL, LOGIN_POLICY.email()),
        Arguments.of(
            AuthRateLimitEndpoint.GOOGLE_CHALLENGE,
            RateLimitScope.IP,
            GOOGLE_CHALLENGE_POLICY.ip()),
        Arguments.of(
            AuthRateLimitEndpoint.GOOGLE_LOGIN, RateLimitScope.IP, GOOGLE_LOGIN_POLICY.ip()),
        Arguments.of(AuthRateLimitEndpoint.REFRESH, RateLimitScope.IP, REFRESH_POLICY.ip()),
        Arguments.of(AuthRateLimitEndpoint.LOGOUT, RateLimitScope.IP, LOGOUT_POLICY.ip()),
        Arguments.of(
            AuthRateLimitEndpoint.TENANT_CONTEXT, RateLimitScope.IP, TENANT_CONTEXT_POLICY.ip()));
  }

  @ParameterizedTest
  @MethodSource("allRateLimitPolicies")
  @DisplayName("すべてのAPIおよび制限種別に正しい設定を適用する")
  void appliesCorrectRateLimitPolicy(
      AuthRateLimitEndpoint endpoint, RateLimitScope scope, LimitPolicy policy) {

    String identifier = scope == RateLimitScope.IP ? IP : EMAIL;

    String hash = hasher.hash(endpoint, scope, identifier);

    when(repository.consume(endpoint, scope, hash, policy)).thenReturn(RateLimitResult.permitted());

    if (scope == RateLimitScope.IP) {

      service.checkIp(endpoint, identifier);

    } else {

      service.checkEmail(endpoint, identifier);
    }

    verify(repository).consume(endpoint, scope, hash, policy);

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("Refresh APIではメール単位の制限を許可しない")
  void rejectsEmailRateLimitForRefresh() {

    assertThatThrownBy(() -> service.checkEmail(AuthRateLimitEndpoint.REFRESH, EMAIL))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Refresh endpoint supports IP rate limiting only.");

    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("Logout APIではメール単位の制限を許可しない")
  void rejectsEmailRateLimitForLogout() {

    assertThatThrownBy(() -> service.checkEmail(AuthRateLimitEndpoint.LOGOUT, EMAIL))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Logout endpoint supports IP rate limiting only.");

    verifyNoInteractions(repository);
  }

  @ParameterizedTest
  @CsvSource({
    "GOOGLE_CHALLENGE, Google Challenge endpoint supports IP rate limiting only.",
    "GOOGLE_LOGIN, Google Login endpoint supports IP rate limiting only."
  })
  @DisplayName("Google認証APIではメール単位の制限を許可しない")
  void rejectsEmailRateLimitForGoogleEndpoints(
      AuthRateLimitEndpoint endpoint, String expectedMessage) {

    assertThatThrownBy(() -> service.checkEmail(endpoint, EMAIL))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(expectedMessage);

    verifyNoInteractions(repository);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthRateLimitEndpoint.class,
      names = {"GOOGLE_CHALLENGE", "GOOGLE_LOGIN"})
  @DisplayName("Google認証APIのRedis障害時はFail Closedとする")
  void rejectsGoogleAuthenticationWhenRedisIsUnavailable(AuthRateLimitEndpoint endpoint) {

    LimitPolicy policy =
        endpoint == AuthRateLimitEndpoint.GOOGLE_CHALLENGE
            ? GOOGLE_CHALLENGE_POLICY.ip()
            : GOOGLE_LOGIN_POLICY.ip();

    String hash = hasher.hash(endpoint, RateLimitScope.IP, IP);

    when(repository.consume(endpoint, RateLimitScope.IP, hash, policy))
        .thenThrow(new RedisConnectionFailureException("Redis unavailable."));

    assertThatThrownBy(() -> service.checkIp(endpoint, IP))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.RATE_LIMIT_UNAVAILABLE);

              assertThat(exception.getCause()).isNull();
            });

    verify(repository).consume(endpoint, RateLimitScope.IP, hash, policy);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthRateLimitEndpoint.class,
      names = {"GOOGLE_CHALLENGE", "GOOGLE_LOGIN"})
  @DisplayName("Google認証APIの制限超過時にRetry-After付きの例外を送出する")
  void rejectsGoogleAuthenticationWhenRateLimitExceeded(AuthRateLimitEndpoint endpoint) {

    LimitPolicy policy =
        endpoint == AuthRateLimitEndpoint.GOOGLE_CHALLENGE
            ? GOOGLE_CHALLENGE_POLICY.ip()
            : GOOGLE_LOGIN_POLICY.ip();

    String hash = hasher.hash(endpoint, RateLimitScope.IP, IP);

    when(repository.consume(endpoint, RateLimitScope.IP, hash, policy))
        .thenReturn(RateLimitResult.rejected(45001));

    assertThatThrownBy(() -> service.checkIp(endpoint, IP))
        .isInstanceOfSatisfying(
            AuthRateLimitExceededException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.RATE_LIMIT_EXCEEDED);

              assertThat(exception.getRetryAfterSeconds()).isEqualTo(46L);
            });

    verify(repository).consume(endpoint, RateLimitScope.IP, hash, policy);

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   ", "\t", "\n"})
  @DisplayName("不正なメールアドレス識別子ではRedisにアクセスしない")
  void rejectsInvalidEmailIdentifier(String email) {

    assertThatThrownBy(() -> service.checkEmail(AuthRateLimitEndpoint.SIGNUP, email))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(repository);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "   ", "\t"})
  @DisplayName("空白のIP識別子ではRedisにアクセスしない")
  void rejectsInvalidIpIdentifier(String ip) {

    assertThatThrownBy(() -> service.checkIp(AuthRateLimitEndpoint.SIGNUP, ip))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("不正なRedisデータエラーを503に変換せず伝播する")
  void propagatesUnexpectedRedisDataError() {

    InvalidDataAccessResourceUsageException failure =
        new InvalidDataAccessResourceUsageException("Invalid rate limit request count");

    when(repository.consume(any(), any(), anyString(), any())).thenThrow(failure);

    assertThatThrownBy(() -> service.checkEmail(AuthRateLimitEndpoint.SIGNUP, EMAIL))
        .isSameAs(failure);

    verify(repository)
        .consume(
            eq(AuthRateLimitEndpoint.SIGNUP),
            eq(RateLimitScope.EMAIL),
            anyString(),
            eq(SIGNUP_POLICY.email()));

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @EnumSource(RateLimitScope.class)
  @DisplayName("Redis接続リセットがラップされている場合も503として処理する")
  void rejectsWrappedRedisConnectionReset(RateLimitScope scope) {

    RedisSystemException failure =
        new RedisSystemException(
            "Redis exception", new RedisException(new SocketException("Connection reset")));

    when(repository.consume(any(), any(), anyString(), any())).thenThrow(failure);

    assertThatThrownBy(
            () -> {
              if (scope == RateLimitScope.IP) {

                service.checkIp(AuthRateLimitEndpoint.SIGNUP, IP);

              } else {

                service.checkEmail(AuthRateLimitEndpoint.SIGNUP, EMAIL);
              }
            })
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.RATE_LIMIT_UNAVAILABLE));

    verify(repository)
        .consume(
            eq(AuthRateLimitEndpoint.SIGNUP),
            eq(scope),
            anyString(),
            eq(scope == RateLimitScope.IP ? SIGNUP_POLICY.ip() : SIGNUP_POLICY.email()));

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @MethodSource("wrappedInfrastructureFailures")
  @DisplayName("RedisSystemExceptionに含まれる通信障害を503として処理する")
  void rejectsWrappedInfrastructureFailures(Throwable cause) {

    RedisSystemException failure =
        new RedisSystemException("Redis exception", new RedisException(cause));

    when(repository.consume(any(), any(), anyString(), any())).thenThrow(failure);

    assertThatThrownBy(() -> service.checkIp(AuthRateLimitEndpoint.SIGNUP, IP))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(AuthErrorCode.RATE_LIMIT_UNAVAILABLE));

    verify(repository)
        .consume(
            eq(AuthRateLimitEndpoint.SIGNUP),
            eq(RateLimitScope.IP),
            anyString(),
            eq(SIGNUP_POLICY.ip()));

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @MethodSource("unexpectedRedisSystemFailures")
  @DisplayName("通信障害以外のRedisSystemExceptionはそのまま伝播する")
  void propagatesUnexpectedRedisSystemException(RedisSystemException failure) {

    when(repository.consume(any(), any(), anyString(), any())).thenThrow(failure);

    assertThatThrownBy(() -> service.checkEmail(AuthRateLimitEndpoint.SIGNUP, EMAIL))
        .isSameAs(failure);

    verify(repository)
        .consume(
            eq(AuthRateLimitEndpoint.SIGNUP),
            eq(RateLimitScope.EMAIL),
            anyString(),
            eq(SIGNUP_POLICY.email()));

    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("ログイン時のメールアドレスを正規化して制限する")
  void normalizesLoginEmailForRateLimiting() {

    String normalizedHash = hasher.hash(AuthRateLimitEndpoint.LOGIN, RateLimitScope.EMAIL, EMAIL);

    when(repository.consume(
            AuthRateLimitEndpoint.LOGIN,
            RateLimitScope.EMAIL,
            normalizedHash,
            LOGIN_POLICY.email()))
        .thenReturn(RateLimitResult.permitted());

    service.checkEmail(AuthRateLimitEndpoint.LOGIN, "  USER@EXAMPLE.COM  ");

    verify(repository)
        .consume(
            AuthRateLimitEndpoint.LOGIN,
            RateLimitScope.EMAIL,
            normalizedHash,
            LOGIN_POLICY.email());

    verifyNoMoreInteractions(repository);
  }

  @ParameterizedTest
  @EnumSource(RateLimitScope.class)
  @DisplayName("ログイン制限のRedis障害時はFail Closedとする")
  void rejectsLoginWhenRedisIsUnavailable(RateLimitScope scope) {

    String identifier = scope == RateLimitScope.IP ? IP : EMAIL;

    String hash = hasher.hash(AuthRateLimitEndpoint.LOGIN, scope, identifier);

    LimitPolicy policy = scope == RateLimitScope.IP ? LOGIN_POLICY.ip() : LOGIN_POLICY.email();

    when(repository.consume(AuthRateLimitEndpoint.LOGIN, scope, hash, policy))
        .thenThrow(new RedisConnectionFailureException("Redis unavailable."));

    assertThatThrownBy(
            () -> {
              if (scope == RateLimitScope.IP) {

                service.checkIp(AuthRateLimitEndpoint.LOGIN, identifier);

              } else {

                service.checkEmail(AuthRateLimitEndpoint.LOGIN, identifier);
              }
            })
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.RATE_LIMIT_UNAVAILABLE);

              assertThat(exception.getCause()).isNull();
            });

    verify(repository).consume(AuthRateLimitEndpoint.LOGIN, scope, hash, policy);

    verifyNoMoreInteractions(repository);
  }

  private static Stream<RedisSystemException> unexpectedRedisSystemFailures() {

    return Stream.of(
        new RedisSystemException(
            "Redis exception",
            new RedisCommandExecutionException("ERR Invalid rate limit request count")),
        new RedisSystemException(
            "Redis exception", new IllegalStateException("Unexpected Redis state")),
        new RedisSystemException("Redis exception", null));
  }

  private static Stream<Throwable> wrappedInfrastructureFailures() {

    return Stream.of(
        new SocketTimeoutException("Socket timed out"),
        new ClosedChannelException(),
        new RedisConnectionFailureException("Redis unavailable"),
        new QueryTimeoutException("Redis command timed out"));
  }

  @Test
  @DisplayName("会社コンテキストAPIはメール単位の制限を許可しない")
  void rejectsTenantContextEmailScope() {
    assertThatThrownBy(() -> service.checkEmail(AuthRateLimitEndpoint.TENANT_CONTEXT, EMAIL))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Tenant Context endpoint supports IP rate limiting only.");
    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("会社コンテキスト制限超過時はRetry-Afterを返す")
  void rejectsTenantContextRateLimitExceeded() {
    var endpoint = AuthRateLimitEndpoint.TENANT_CONTEXT;
    String hash = hasher.hash(endpoint, RateLimitScope.IP, IP);
    when(repository.consume(endpoint, RateLimitScope.IP, hash, TENANT_CONTEXT_POLICY.ip()))
        .thenReturn(RateLimitResult.rejected(45001));
    assertThatThrownBy(() -> service.checkIp(endpoint, IP))
        .isInstanceOfSatisfying(
            AuthRateLimitExceededException.class,
            e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(46L));
    verify(repository).consume(endpoint, RateLimitScope.IP, hash, TENANT_CONTEXT_POLICY.ip());
    verifyNoMoreInteractions(repository);
  }

  @Test
  @DisplayName("会社コンテキスト制限のRedis障害時はFail Closedとする")
  void rejectsTenantContextRateLimitUnavailable() {
    var endpoint = AuthRateLimitEndpoint.TENANT_CONTEXT;
    String hash = hasher.hash(endpoint, RateLimitScope.IP, IP);
    when(repository.consume(endpoint, RateLimitScope.IP, hash, TENANT_CONTEXT_POLICY.ip()))
        .thenThrow(new RedisConnectionFailureException("Redis unavailable."));
    assertThatThrownBy(() -> service.checkIp(endpoint, IP))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(AuthErrorCode.RATE_LIMIT_UNAVAILABLE));
    verify(repository).consume(endpoint, RateLimitScope.IP, hash, TENANT_CONTEXT_POLICY.ip());
    verifyNoMoreInteractions(repository);
  }
}
