package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.config.AuthRateLimitProperties;
import com.sisa.domain.auth.config.AuthRateLimitProperties.EndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitIdentifierHasher;
import com.sisa.domain.auth.ratelimit.RateLimitResult;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import com.sisa.domain.auth.repository.AuthRateLimitRepository;
import com.sisa.global.error.BusinessException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;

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

  @Mock private AuthRateLimitRepository repository;

  private RateLimitIdentifierHasher hasher;

  private AuthRateLimitService service;

  @BeforeEach
  void setUp() {

    AuthRateLimitProperties properties =
        new AuthRateLimitProperties(
            SECRET, List.of(), SIGNUP_POLICY, VERIFY_EMAIL_POLICY, RESEND_POLICY);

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
}
