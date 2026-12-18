package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.config.AuthRateLimitProperties;
import com.sisa.domain.auth.config.AuthRateLimitProperties.EndpointPolicy;
import com.sisa.domain.auth.config.AuthRateLimitProperties.LimitPolicy;
import com.sisa.domain.auth.error.AuthRateLimitExceededException;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitIdentifierHasher;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import com.sisa.domain.auth.repository.AuthRateLimitRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.mail.internet.MimeMessage;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "app.auth.rate-limit.trusted-proxies[0]=172.30.54.10",
      "app.auth.rate-limit.signup.ip.max-requests=8",
      "app.auth.rate-limit.signup.email.max-requests=2",
      "app.auth.rate-limit.verify-email.ip.max-requests=8",
      "app.auth.rate-limit.verify-email.email.max-requests=8",
      "app.auth.rate-limit.resend-verification-code.ip.max-requests=8",
      "app.auth.rate-limit.resend-verification-code.email.max-requests=6",
      "app.auth.rate-limit.login.ip.max-requests=30",
      "app.auth.rate-limit.login.email.max-requests=5",
      "app.auth.rate-limit.google-challenge.ip.max-requests=6",
      "app.auth.rate-limit.google-login.ip.max-requests=7",
      "app.auth.rate-limit.refresh.ip.max-requests=8",
      "app.auth.rate-limit.logout.ip.max-requests=8",
      "app.auth.rate-limit.tenant-context.ip.max-requests=6"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestcontainersConfiguration.class, SignupIntegrationTest.MailpitConfiguration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("認証API Rate Limiting・Security統合テスト")
class AuthRateLimitIntegrationTest {

  private static final String RAW_PASSWORD = "TestPassword123!";

  private static final String WRONG_PASSWORD = "WrongPassword123!";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String IP_A = "192.0.2.10";

  private static final String IP_B = "192.0.2.20";

  private static final String TRUSTED_PROXY = "172.30.54.10";

  private static final String RATE_LIMIT_PREFIX = "auth:rate-limit:";

  private static final String VERIFICATION_PREFIX = "auth:email-verification:";

  private static final String COOLDOWN_PREFIX = "auth:email-verification:cooldown:";

  private static final String RESEND_COUNT_PREFIX = "auth:email-verification:resend-count:";

  private final String email = "rate-limit-" + UUID.randomUUID() + "@example.com";

  @Autowired private MockMvc mockMvc;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private UserRepository userRepository;

  @Autowired private AuthRateLimitProperties properties;

  @Autowired private RateLimitIdentifierHasher identifierHasher;

  @Autowired private AuthRateLimitService rateLimitService;

  @MockitoSpyBean private AuthService authService;

  @MockitoSpyBean private LoginService loginService;

  @MockitoSpyBean private GoogleChallengeService googleChallengeService;

  @MockitoSpyBean private GoogleLoginService googleLoginService;

  @MockitoSpyBean private AuthRateLimitRepository rateLimitRepository;

  @MockitoSpyBean private VerificationMailService verificationMailService;

  @MockitoSpyBean private JavaMailSender javaMailSender;

  @AfterEach
  void cleanUp() {

    userRepository
        .findByEmail(email)
        .ifPresent(
            user -> {
              long userId = user.getId();

              redisTemplate.delete(
                  List.of(verificationKey(userId), cooldownKey(userId), resendCountKey(userId)));

              jdbcTemplate.update("DELETE FROM oauth_accounts WHERE user_id = ?", userId);

              jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", userId);

              jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            });

    // テスト専用RedisコンテナのRate Limitingデータのみ削除する。
    Set<String> keys = redisTemplate.keys(RATE_LIMIT_PREFIX + "*");

    if (keys != null && !keys.isEmpty()) {

      redisTemplate.delete(keys);
    }
  }

  @ParameterizedTest
  @EnumSource(AuthRateLimitEndpoint.class)
  @DisplayName("CSRF検証より先にIP単位のリクエスト制限を適用する")
  void appliesIpRateLimitBeforeCsrf(AuthRateLimitEndpoint endpoint) throws Exception {

    LimitPolicy policy = ipPolicy(endpoint);

    String key = rateLimitKey(endpoint, RateLimitScope.IP, IP_A);

    for (int i = 0; i < policy.maxRequests(); i++) {

      mockMvc
          .perform(request(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456")))
          .andExpect(status().isForbidden());
    }

    assertCounter(key, policy.maxRequests(), policy.window());

    Long previousTtl = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);

    assertRateLimited(
        mockMvc.perform(
            request(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456"))
                .with(csrf().asHeader())),
        endpoint,
        policy.window());

    assertCounter(key, policy.maxRequests(), policy.window());

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(previousTtl);

    assertThat(redisTemplate.hasKey(rateLimitKey(endpoint, RateLimitScope.EMAIL, email))).isFalse();

    assertNoBusinessProcessing();

    assertThat(countUsers()).isZero();

    assertThat(countCredentials()).isZero();
  }

  @Test
  @DisplayName("同一リクエストでIP制限とメール制限をそれぞれ一度だけ実行する")
  void consumesEachCounterExactlyOnce() throws Exception {

    registerUser();

    assertCounter(
        rateLimitKey(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, IP_A),
        1,
        properties.signup().ip().window());

    assertCounter(
        rateLimitKey(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, email),
        1,
        properties.signup().email().window());

    assertThat(countUsers()).isEqualTo(1L);

    assertThat(countCredentials()).isEqualTo(1L);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthRateLimitEndpoint.class,
      names = {"REFRESH", "LOGOUT", "GOOGLE_CHALLENGE", "GOOGLE_LOGIN", "TENANT_CONTEXT"},
      mode = EnumSource.Mode.EXCLUDE)
  @DisplayName("不正なJSONや入力値ではメールアドレス単位の制限を消費しない")
  void skipsEmailRateLimitForInvalidRequests(AuthRateLimitEndpoint endpoint) throws Exception {

    mockMvc
        .perform(request(endpoint, IP_A, "{\"email\":").with(csrf().asHeader()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_MALFORMED_JSON"));

    mockMvc
        .perform(
            request(endpoint, IP_A, body(endpoint, email, "x", "123456")).with(csrf().asHeader()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));

    mockMvc
        .perform(
            request(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456"))
                .with(csrf().useInvalidToken()))
        .andExpect(status().isForbidden());

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.IP, IP_A), 3, endpointPolicy(endpoint).ip().window());

    assertThat(redisTemplate.hasKey(rateLimitKey(endpoint, RateLimitScope.EMAIL, email))).isFalse();

    assertNoBusinessProcessing();
  }

  @Test
  @DisplayName("メールアドレスの大文字小文字やIP変更で会員登録制限を回避できない")
  void preventsSignupEmailRateLimitBypass() throws Exception {

    PendingUser pending = registerUser();

    perform(
            AuthRateLimitEndpoint.SIGNUP,
            IP_A,
            body(
                AuthRateLimitEndpoint.SIGNUP,
                email.toUpperCase(Locale.ROOT),
                RAW_PASSWORD,
                "123456"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("AUTH_EMAIL_ALREADY_EXISTS"));

    clearBusinessInvocations();

    String emailKey = rateLimitKey(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.EMAIL, email);

    Long previousTtl = redisTemplate.getExpire(emailKey, TimeUnit.MILLISECONDS);

    assertRateLimited(
        perform(
            AuthRateLimitEndpoint.SIGNUP,
            IP_B,
            body(AuthRateLimitEndpoint.SIGNUP, email, RAW_PASSWORD, "123456")),
        AuthRateLimitEndpoint.SIGNUP,
        properties.signup().email().window());

    assertCounter(emailKey, 2, properties.signup().email().window());

    assertThat(redisTemplate.getExpire(emailKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(previousTtl);

    assertCounter(
        rateLimitKey(AuthRateLimitEndpoint.SIGNUP, RateLimitScope.IP, IP_B),
        1,
        properties.signup().ip().window());

    assertNoBusinessProcessing();

    assertPendingUser(pending.userId());

    assertThat(countUsers()).isEqualTo(1L);
    assertThat(countCredentials()).isEqualTo(1L);
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthRateLimitEndpoint.class,
      names = {"VERIFY_EMAIL", "RESEND_VERIFICATION_CODE"})
  @DisplayName("存在しない会員へのリクエストにもメールアドレス単位の制限を適用する")
  void limitsRequestsForUnknownEmail(AuthRateLimitEndpoint endpoint) throws Exception {

    LimitPolicy policy = endpointPolicy(endpoint).email();

    String expectedError =
        endpoint == AuthRateLimitEndpoint.VERIFY_EMAIL
            ? "AUTH_EMAIL_VERIFICATION_FAILED"
            : "AUTH_VERIFICATION_RESEND_FAILED";

    for (int i = 0; i < policy.maxRequests(); i++) {

      perform(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value(expectedError));
    }

    clearBusinessInvocations();

    assertRateLimited(
        perform(
            endpoint, IP_B, body(endpoint, email.toUpperCase(Locale.ROOT), RAW_PASSWORD, "123456")),
        endpoint,
        policy.window());

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.EMAIL, email), policy.maxRequests(), policy.window());

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.IP, IP_B), 1, endpointPolicy(endpoint).ip().window());

    assertNoBusinessProcessing();

    assertThat(countUsers()).isZero();
    assertThat(countCredentials()).isZero();
  }

  @Test
  @DisplayName("メール制限超過時は新規会員および認証情報を作成しない")
  void preventsSignupSideEffectsWhenEmailLimitIsExceeded() throws Exception {

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.SIGNUP;

    exhaustEmailLimit(endpoint);

    assertRateLimited(
        perform(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456")),
        endpoint,
        endpointPolicy(endpoint).email().window());

    assertNoBusinessProcessing();

    assertThat(countUsers()).isZero();
    assertThat(countCredentials()).isZero();

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.IP, IP_A), 1, endpointPolicy(endpoint).ip().window());
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthRateLimitEndpoint.class,
      names = {"VERIFY_EMAIL", "RESEND_VERIFICATION_CODE"})
  @DisplayName("メール制限超過時は既存の会員情報および認証コードを変更しない")
  void preservesVerificationStateWhenRateLimited(AuthRateLimitEndpoint endpoint) throws Exception {

    PendingUser pending = registerUser();

    long userId = pending.userId();

    VerificationState previousState = verificationState(userId);

    Long previousTtl = redisTemplate.getExpire(verificationKey(userId), TimeUnit.MILLISECONDS);

    exhaustEmailLimit(endpoint);

    clearBusinessInvocations();

    assertRateLimited(
        perform(endpoint, IP_B, body(endpoint, email, RAW_PASSWORD, pending.code())),
        endpoint,
        endpointPolicy(endpoint).email().window());

    assertNoBusinessProcessing();

    assertPendingUser(userId);

    assertThat(verificationState(userId)).isEqualTo(previousState);

    assertThat(redisTemplate.getExpire(verificationKey(userId), TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(previousTtl);

    assertThat(countUsers()).isEqualTo(1L);
    assertThat(countCredentials()).isEqualTo(1L);

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.IP, IP_B), 1, endpointPolicy(endpoint).ip().window());
  }

  @Test
  @DisplayName("信頼できるProxyからのX-Real-IPのみ使用する")
  void trustsOnlyConfiguredProxy() throws Exception {

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.SIGNUP;

    String requestBody = body(endpoint, email, RAW_PASSWORD, "123456");

    for (int i = 0; i < properties.signup().ip().maxRequests(); i++) {

      mockMvc
          .perform(
              request(endpoint, TRUSTED_PROXY, requestBody)
                  .header("X-Real-IP", IP_A)
                  .header("X-Forwarded-For", IP_B))
          .andExpect(status().isForbidden());
    }

    assertRateLimited(
        mockMvc.perform(
            request(endpoint, TRUSTED_PROXY, requestBody)
                .header("X-Real-IP", IP_A)
                .header("X-Forwarded-For", "198.51.100.100")
                .header("Forwarded", "for=198.51.100.200")),
        endpoint,
        properties.signup().ip().window());

    mockMvc
        .perform(
            request(endpoint, IP_B, requestBody)
                .header("X-Real-IP", IP_A)
                .header("X-Forwarded-For", IP_A))
        .andExpect(status().isForbidden());

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.IP, IP_A),
        properties.signup().ip().maxRequests(),
        properties.signup().ip().window());

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.IP, IP_B), 1, properties.signup().ip().window());

    assertThat(redisTemplate.hasKey(rateLimitKey(endpoint, RateLimitScope.IP, TRUSTED_PROXY)))
        .isFalse();

    assertNoBusinessProcessing();
  }

  @Test
  @DisplayName("制限期間の満了後にAPIリクエストを再び受け付ける")
  void acceptsRequestsAfterRateLimitExpiration() throws Exception {

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.SIGNUP;

    LimitPolicy policy = endpointPolicy(endpoint).ip();

    String key = rateLimitKey(endpoint, RateLimitScope.IP, IP_A);

    for (int i = 0; i < policy.maxRequests(); i++) {

      mockMvc
          .perform(request(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456")))
          .andExpect(status().isForbidden());
    }

    assertRateLimited(
        mockMvc.perform(request(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456"))),
        endpoint,
        policy.window());

    // 実際のTTL満了を短時間で検証するためのテスト専用操作。
    redisTemplate.expire(key, Duration.ofMillis(100));

    awaitExpiration(key);

    mockMvc
        .perform(request(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456")))
        .andExpect(status().isForbidden());

    assertCounter(key, 1, policy.window());

    assertNoBusinessProcessing();
  }

  @Test
  @DisplayName("制限対象外のAPIではRate Limitingデータを作成しない")
  void doesNotLimitUnrelatedEndpoints() throws Exception {

    mockMvc.perform(get("/api/auth/csrf")).andExpect(status().isOk());

    mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());

    mockMvc.perform(get("/api/auth/signup")).andExpect(status().isUnauthorized());

    assertThat(redisTemplate.keys(RATE_LIMIT_PREFIX + "*")).isEmpty();

    assertNoBusinessProcessing();
  }

  @ParameterizedTest
  @EnumSource(RateLimitScope.class)
  @DisplayName("不正なRedisカウンターが存在する場合は500を返す")
  void rejectsCorruptedRedisCounter(RateLimitScope scope) throws Exception {

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.SIGNUP;

    String identifier = scope == RateLimitScope.IP ? IP_A : email;

    String key = rateLimitKey(endpoint, scope, identifier);

    redisTemplate.opsForValue().set(key, "invalid", Duration.ofSeconds(30));

    perform(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));

    assertThat(redisTemplate.opsForValue().get(key)).isEqualTo("invalid");

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(30_000L);

    assertNoBusinessProcessing();

    assertThat(countUsers()).isZero();
    assertThat(countCredentials()).isZero();
  }

  @ParameterizedTest
  @CsvSource({"IP, CONNECTION", "IP, TIMEOUT", "EMAIL, CONNECTION", "EMAIL, TIMEOUT"})
  @DisplayName("Redis障害時は認証処理を実行せず503を返す")
  void failsClosedForRedisInfrastructureErrors(RateLimitScope scope, String failureType)
      throws Exception {

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.SIGNUP;

    RuntimeException failure =
        "CONNECTION".equals(failureType)
            ? new RedisConnectionFailureException("Simulated Redis connection failure.")
            : new QueryTimeoutException("Simulated Redis command timeout.");

    doThrow(failure)
        .when(rateLimitRepository)
        .consume(eq(endpoint), eq(scope), anyString(), any(LimitPolicy.class));

    perform(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, "123456"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_UNAVAILABLE"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));

    assertNoBusinessProcessing();

    assertThat(countUsers()).isZero();
    assertThat(countCredentials()).isZero();

    assertThat(redisTemplate.hasKey(rateLimitKey(endpoint, RateLimitScope.EMAIL, email))).isFalse();

    String ipKey = rateLimitKey(endpoint, RateLimitScope.IP, IP_A);

    if (scope == RateLimitScope.EMAIL) {

      assertCounter(ipKey, 1, properties.signup().ip().window());

    } else {

      assertThat(redisTemplate.hasKey(ipKey)).isFalse();
    }
  }

  @Test
  @DisplayName("Rate Limiting導入後も会員登録およびメール認証が正常に完了する")
  void preservesSuccessfulSignupAndVerification() throws Exception {

    PendingUser pending = registerUser();

    clearBusinessInvocations();

    perform(
            AuthRateLimitEndpoint.VERIFY_EMAIL,
            IP_A,
            body(AuthRateLimitEndpoint.VERIFY_EMAIL, email, RAW_PASSWORD, pending.code()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    User user = userRepository.findById(pending.userId()).orElseThrow();

    assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(user.getEmailVerifiedAt()).isNotNull();

    assertThat(redisTemplate.hasKey(verificationKey(pending.userId()))).isFalse();

    assertCounter(
        rateLimitKey(AuthRateLimitEndpoint.VERIFY_EMAIL, RateLimitScope.EMAIL, email),
        1,
        properties.verifyEmail().email().window());

    verifyNoInteractions(verificationMailService, javaMailSender);
  }

  @Test
  @DisplayName("既存の認証コード試行回数制限を維持する")
  void preservesVerificationAttemptLimit() throws Exception {

    PendingUser pending = registerUser();

    String incorrectCode = "000000".equals(pending.code()) ? "000001" : "000000";

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.VERIFY_EMAIL;

    for (int i = 0; i < 4; i++) {

      perform(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, incorrectCode))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_CODE_INVALID"));
    }

    perform(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, incorrectCode))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_ATTEMPTS_EXCEEDED"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));

    perform(endpoint, IP_A, body(endpoint, email, RAW_PASSWORD, pending.code()))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_ATTEMPTS_EXCEEDED"));

    assertPendingUser(pending.userId());

    assertThat(redisTemplate.opsForHash().get(verificationKey(pending.userId()), "attempts"))
        .isEqualTo("5");

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.EMAIL, email),
        6,
        properties.verifyEmail().email().window());
  }

  @Test
  @DisplayName("既存の再発行間隔および最大再発行回数を維持する")
  void preservesVerificationResendLimits() throws Exception {

    PendingUser pending = registerUser();

    long userId = pending.userId();

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.RESEND_VERIFICATION_CODE;

    String requestBody = body(endpoint, email, RAW_PASSWORD, pending.code());

    clearBusinessInvocations();

    perform(endpoint, IP_A, requestBody)
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_RESEND_COOLDOWN"));

    verifyNoInteractions(verificationMailService, javaMailSender);

    for (int i = 0; i < 3; i++) {

      // 60秒の再発行間隔が満了した状態を再現する。
      redisTemplate.delete(cooldownKey(userId));

      perform(endpoint, IP_A, requestBody)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.verificationDeliveryStatus").value("SENT"));
    }

    assertThat(redisTemplate.opsForValue().get(resendCountKey(userId))).isEqualTo("3");

    assertThat(redisTemplate.getExpire(resendCountKey(userId), TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(3_600_000L);

    verify(javaMailSender, times(3)).send(any(MimeMessage.class));

    clearBusinessInvocations();

    redisTemplate.delete(cooldownKey(userId));

    perform(endpoint, IP_A, requestBody)
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_RESEND_LIMIT_EXCEEDED"))
        .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));

    verifyNoInteractions(verificationMailService, javaMailSender);

    assertThat(redisTemplate.opsForValue().get(resendCountKey(userId))).isEqualTo("3");

    assertPendingUser(userId);

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.EMAIL, email),
        5,
        properties.resendVerificationCode().email().window());
  }

  @Test
  @DisplayName("パスワードが一致しない場合でもメール制限回数を消費する")
  void countsFailedPasswordVerification() throws Exception {

    PendingUser pending = registerUser();

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.VERIFY_EMAIL;

    perform(endpoint, IP_A, body(endpoint, email, WRONG_PASSWORD, pending.code()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("AUTH_EMAIL_VERIFICATION_FAILED"));

    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.EMAIL, email),
        1,
        properties.verifyEmail().email().window());

    assertThat(redisTemplate.opsForHash().get(verificationKey(pending.userId()), "attempts"))
        .isEqualTo("0");

    assertPendingUser(pending.userId());
  }

  @Test
  @DisplayName("ログイン時のメールアドレス制限を実Redisで検証する")
  void limitsLoginAttemptsByNormalizedEmail() {

    AuthRateLimitEndpoint endpoint = AuthRateLimitEndpoint.LOGIN;

    LimitPolicy policy = properties.login().email();

    String key = rateLimitKey(endpoint, RateLimitScope.EMAIL, email);

    String normalizedVariant = "  " + email.toUpperCase(Locale.ROOT) + "  ";

    assertThat(policy.maxRequests()).isEqualTo(5);

    assertThat(policy.window()).isEqualTo(Duration.ofMinutes(5));

    for (int i = 0; i < 5; i++) {

      String attemptedEmail = i % 2 == 0 ? email : normalizedVariant;

      rateLimitService.checkEmail(endpoint, attemptedEmail);
    }

    assertCounter(key, 5, policy.window());

    Long ttlBefore = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);

    assertThatThrownBy(() -> rateLimitService.checkEmail(endpoint, normalizedVariant))
        .isInstanceOfSatisfying(
            AuthRateLimitExceededException.class,
            exception -> {
              assertThat(exception.getRetryAfterSeconds()).isPositive().isLessThanOrEqualTo(300L);
            });

    assertCounter(key, 5, policy.window());

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(ttlBefore);
  }

  @Test
  @DisplayName("ログイン制限と会員登録制限を独立して管理する")
  void isolatesLoginAndSignupRateLimits() {

    AuthRateLimitEndpoint login = AuthRateLimitEndpoint.LOGIN;

    AuthRateLimitEndpoint signup = AuthRateLimitEndpoint.SIGNUP;

    for (int i = 0; i < 5; i++) {

      rateLimitService.checkEmail(login, email);
    }

    assertThatThrownBy(() -> rateLimitService.checkEmail(login, email))
        .isInstanceOf(AuthRateLimitExceededException.class);

    rateLimitService.checkEmail(signup, email);

    String loginKey = rateLimitKey(login, RateLimitScope.EMAIL, email);

    String signupKey = rateLimitKey(signup, RateLimitScope.EMAIL, email);

    assertThat(loginKey).isNotEqualTo(signupKey);

    assertCounter(loginKey, 5, properties.login().email().window());

    assertCounter(signupKey, 1, properties.signup().email().window());
  }

  @Test
  @DisplayName("Google認証のIP制限設定を正しくバインドする")
  void bindsGoogleRateLimitPolicies() {
    assertThat(properties.googleChallenge().ip().maxRequests()).isEqualTo(6);
    assertThat(properties.googleChallenge().ip().window()).isEqualTo(Duration.ofMinutes(1));
    assertThat(properties.googleLogin().ip().maxRequests()).isEqualTo(7);
    assertThat(properties.googleLogin().ip().window()).isEqualTo(Duration.ofMinutes(1));
  }

  @ParameterizedTest
  @EnumSource(
      value = AuthRateLimitEndpoint.class,
      names = {"GOOGLE_CHALLENGE", "GOOGLE_LOGIN"})
  @DisplayName("Google認証のIP制限を他のログインAPIから分離する")
  void isolatesGoogleRateLimitCounters(AuthRateLimitEndpoint endpoint) throws Exception {
    AuthRateLimitEndpoint other =
        endpoint == AuthRateLimitEndpoint.GOOGLE_CHALLENGE
            ? AuthRateLimitEndpoint.GOOGLE_LOGIN
            : AuthRateLimitEndpoint.GOOGLE_CHALLENGE;
    LimitPolicy policy = ipPolicy(endpoint);
    String requestBody = body(endpoint, email, RAW_PASSWORD, "123456");

    for (int i = 0; i < policy.maxRequests(); i++) {
      mockMvc.perform(request(endpoint, IP_A, requestBody)).andExpect(status().isForbidden());
    }
    assertRateLimited(
        mockMvc.perform(request(endpoint, IP_A, requestBody)), endpoint, policy.window());

    for (AuthRateLimitEndpoint independent : List.of(other, AuthRateLimitEndpoint.LOGIN)) {
      mockMvc
          .perform(request(independent, IP_A, body(independent, email, RAW_PASSWORD, "123456")))
          .andExpect(status().isForbidden());
      assertCounter(
          rateLimitKey(independent, RateLimitScope.IP, IP_A), 1, ipPolicy(independent).window());
    }
    mockMvc.perform(request(endpoint, IP_B, requestBody)).andExpect(status().isForbidden());
    assertCounter(rateLimitKey(endpoint, RateLimitScope.IP, IP_B), 1, policy.window());
    assertCounter(
        rateLimitKey(endpoint, RateLimitScope.IP, IP_A), policy.maxRequests(), policy.window());
    assertThat(redisTemplate.keys(RATE_LIMIT_PREFIX + "email:*")).isEmpty();
    assertNoBusinessProcessing();
  }

  private PendingUser registerUser() throws Exception {

    perform(
            AuthRateLimitEndpoint.SIGNUP,
            IP_A,
            body(AuthRateLimitEndpoint.SIGNUP, email, RAW_PASSWORD, "123456"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("SENT"));

    User user = userRepository.findByEmail(email).orElseThrow();

    ArgumentCaptor<String> codeCaptor = ArgumentCaptor.forClass(String.class);

    verify(verificationMailService).sendVerificationCode(eq(email), codeCaptor.capture());

    verify(javaMailSender).send(any(MimeMessage.class));

    String code = codeCaptor.getValue();

    assertThat(code).matches("[0-9]{6}");

    assertPendingUser(user.getId());

    return new PendingUser(user.getId(), code);
  }

  private void exhaustEmailLimit(AuthRateLimitEndpoint endpoint) {

    int maxRequests = endpointPolicy(endpoint).email().maxRequests();

    for (int i = 0; i < maxRequests; i++) {

      rateLimitService.checkEmail(endpoint, email);
    }
  }

  private ResultActions perform(AuthRateLimitEndpoint endpoint, String ip, String requestBody)
      throws Exception {

    return mockMvc.perform(request(endpoint, ip, requestBody).with(csrf().asHeader()));
  }

  private MockHttpServletRequestBuilder request(
      AuthRateLimitEndpoint endpoint, String ip, String requestBody) {

    return post(endpointUrl(endpoint))
        .with(
            request -> {
              request.setRemoteAddr(ip);

              return request;
            })
        .contentType(MediaType.APPLICATION_JSON)
        .content(requestBody);
  }

  private String body(
      AuthRateLimitEndpoint endpoint, String requestEmail, String password, String code) {

    return switch (endpoint) {
      case SIGNUP ->
          """
          {
            "email": "%s",
            "password": "%s",
            "displayName": "%s"
          }
          """
              .formatted(requestEmail, password, DISPLAY_NAME);

      case VERIFY_EMAIL ->
          """
          {
            "email": "%s",
            "password": "%s",
            "code": "%s"
          }
          """
              .formatted(requestEmail, password, code);

      case RESEND_VERIFICATION_CODE, LOGIN ->
          """
          {
            "email": "%s",
            "password": "%s"
          }
          """
              .formatted(requestEmail, password);

      case GOOGLE_LOGIN -> "{\"credential\":\"mock.google.id-token\"}";

      case GOOGLE_CHALLENGE, REFRESH, LOGOUT -> "";

      case TENANT_CONTEXT -> "{\"tenantId\":\"101\"}";
    };
  }

  private void assertRateLimited(
      ResultActions actions, AuthRateLimitEndpoint endpoint, Duration window) throws Exception {

    String retryAfter =
        actions
            .andExpect(status().isTooManyRequests())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(429))
            .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMIT_EXCEEDED"))
            .andExpect(jsonPath("$.detail").value("Too many requests. Please try again later."))
            .andExpect(jsonPath("$.instance").value(endpointUrl(endpoint)))
            .andExpect(content().string(not(containsString(RAW_PASSWORD))))
            .andExpect(content().string(not(containsString(email))))
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andReturn()
            .getResponse()
            .getHeader(HttpHeaders.RETRY_AFTER);

    assertThat(retryAfter).isNotNull();

    assertThat(Long.parseLong(retryAfter)).isPositive().isLessThanOrEqualTo(window.toSeconds());
  }

  private void assertCounter(String key, int expectedCount, Duration window) {

    assertThat(redisTemplate.opsForValue().get(key)).isEqualTo(Integer.toString(expectedCount));

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(window.toMillis());
  }

  private void assertPendingUser(long userId) {

    User user = userRepository.findById(userId).orElseThrow();

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

    assertThat(user.getEmailVerifiedAt()).isNull();
  }

  private void assertNoBusinessProcessing() {

    verifyNoInteractions(
        authService,
        loginService,
        verificationMailService,
        javaMailSender,
        googleChallengeService,
        googleLoginService);
  }

  private void clearBusinessInvocations() {

    clearInvocations(
        authService,
        loginService,
        verificationMailService,
        javaMailSender,
        googleChallengeService,
        googleLoginService);
  }

  private VerificationState verificationState(long userId) {

    return new VerificationState(
        redisTemplate.opsForHash().entries(verificationKey(userId)),
        redisTemplate.opsForValue().get(cooldownKey(userId)),
        redisTemplate.opsForValue().get(resendCountKey(userId)));
  }

  private EndpointPolicy endpointPolicy(AuthRateLimitEndpoint endpoint) {

    return switch (endpoint) {
      case SIGNUP -> properties.signup();

      case VERIFY_EMAIL -> properties.verifyEmail();

      case RESEND_VERIFICATION_CODE -> properties.resendVerificationCode();

      case LOGIN -> properties.login();

      case GOOGLE_CHALLENGE, GOOGLE_LOGIN ->
          throw new IllegalArgumentException("Google uses an IP-only endpoint policy.");

      case REFRESH ->
          throw new IllegalArgumentException("Refresh uses an IP-only endpoint policy.");

      case LOGOUT -> throw new IllegalArgumentException("Logout uses an IP-only endpoint policy.");

      case TENANT_CONTEXT ->
          throw new IllegalArgumentException("Tenant Context uses an IP-only endpoint policy.");
    };
  }

  private LimitPolicy ipPolicy(AuthRateLimitEndpoint endpoint) {

    return switch (endpoint) {
      case SIGNUP -> properties.signup().ip();

      case VERIFY_EMAIL -> properties.verifyEmail().ip();

      case RESEND_VERIFICATION_CODE -> properties.resendVerificationCode().ip();

      case LOGIN -> properties.login().ip();

      case GOOGLE_CHALLENGE -> properties.googleChallenge().ip();

      case GOOGLE_LOGIN -> properties.googleLogin().ip();

      case REFRESH -> properties.refresh().ip();

      case LOGOUT -> properties.logout().ip();

      case TENANT_CONTEXT -> properties.tenantContext().ip();
    };
  }

  @Test
  @DisplayName("LogoutのIP制限をLoginおよびRefreshから分離する")
  void separatesLogoutRateLimitFromLoginAndRefresh() throws Exception {

    rateLimitService.checkIp(AuthRateLimitEndpoint.LOGIN, IP_A);

    rateLimitService.checkIp(AuthRateLimitEndpoint.REFRESH, IP_A);

    for (int i = 0; i < properties.logout().ip().maxRequests(); i++) {

      perform(AuthRateLimitEndpoint.LOGOUT, IP_A, "").andExpect(status().isNoContent());
    }

    assertRateLimited(
        perform(AuthRateLimitEndpoint.LOGOUT, IP_A, ""),
        AuthRateLimitEndpoint.LOGOUT,
        properties.logout().ip().window());

    assertCounter(
        rateLimitKey(AuthRateLimitEndpoint.LOGOUT, RateLimitScope.IP, IP_A),
        properties.logout().ip().maxRequests(),
        properties.logout().ip().window());

    assertCounter(
        rateLimitKey(AuthRateLimitEndpoint.LOGIN, RateLimitScope.IP, IP_A),
        1,
        properties.login().ip().window());

    assertCounter(
        rateLimitKey(AuthRateLimitEndpoint.REFRESH, RateLimitScope.IP, IP_A),
        1,
        properties.refresh().ip().window());

    assertThat(
            redisTemplate.hasKey(
                rateLimitKey(AuthRateLimitEndpoint.LOGOUT, RateLimitScope.EMAIL, email)))
        .isFalse();
  }

  private String rateLimitKey(
      AuthRateLimitEndpoint endpoint, RateLimitScope scope, String identifier) {

    String hash = identifierHasher.hash(endpoint, scope, identifier);

    return RATE_LIMIT_PREFIX + scope.getKey() + ":" + endpoint.getKey() + ":" + hash;
  }

  private static String endpointUrl(AuthRateLimitEndpoint endpoint) {

    return switch (endpoint) {
      case GOOGLE_CHALLENGE -> "/api/auth/google/challenge";
      case GOOGLE_LOGIN -> "/api/auth/google/login";
      default -> "/api/auth/" + endpoint.getKey();
    };
  }

  private static String verificationKey(long userId) {

    return VERIFICATION_PREFIX + userId;
  }

  private static String cooldownKey(long userId) {

    return COOLDOWN_PREFIX + userId;
  }

  private static String resendCountKey(long userId) {

    return RESEND_COUNT_PREFIX + userId;
  }

  private long countUsers() {

    return jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);
  }

  private long countCredentials() {

    return jdbcTemplate.queryForObject(
        """
        SELECT COUNT(*)
        FROM local_credentials lc
        INNER JOIN users u ON lc.user_id = u.id
        WHERE u.email = ?
        """,
        Long.class,
        email);
  }

  private void awaitExpiration(String key) throws InterruptedException {

    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();

    while (Boolean.TRUE.equals(redisTemplate.hasKey(key)) && System.nanoTime() < deadline) {

      Thread.sleep(25);
    }

    assertThat(redisTemplate.hasKey(key)).isFalse();
  }

  private record PendingUser(long userId, String code) {}

  private record VerificationState(
      Map<Object, Object> verificationData, String cooldown, String resendCount) {}

  @Test
  @DisplayName("会社選択と解除はIPカウンターを共有し他の認証APIから分離する")
  void sharesTenantContextCounterAcrossMethods() throws Exception {
    var endpoint = AuthRateLimitEndpoint.TENANT_CONTEXT;
    LimitPolicy policy = properties.tenantContext().ip();
    String key = rateLimitKey(endpoint, RateLimitScope.IP, IP_A);
    rateLimitService.checkIp(AuthRateLimitEndpoint.LOGIN, IP_A);
    rateLimitService.checkIp(AuthRateLimitEndpoint.REFRESH, IP_A);
    rateLimitService.checkIp(AuthRateLimitEndpoint.LOGOUT, IP_A);

    for (int i = 0; i < policy.maxRequests(); i++) {
      var request =
          i % 2 == 0
              ? post(endpointUrl(endpoint))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"tenantId\":\"101\"}")
              : delete(endpointUrl(endpoint));
      mockMvc
          .perform(
              request.with(
                  r -> {
                    r.setRemoteAddr(IP_A);
                    return r;
                  }))
          .andExpect(status().isForbidden());
    }
    assertCounter(key, policy.maxRequests(), policy.window());
    Long ttl = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);
    assertRateLimited(
        mockMvc.perform(
            post(endpointUrl(endpoint))
                .with(
                    r -> {
                      r.setRemoteAddr(IP_A);
                      return r;
                    })),
        endpoint,
        policy.window());
    assertRateLimited(
        mockMvc.perform(
            delete(endpointUrl(endpoint))
                .with(
                    r -> {
                      r.setRemoteAddr(IP_A);
                      return r;
                    })),
        endpoint,
        policy.window());
    assertCounter(key, policy.maxRequests(), policy.window());
    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(ttl);
    assertThat(redisTemplate.hasKey(rateLimitKey(endpoint, RateLimitScope.EMAIL, email))).isFalse();
    for (var other :
        List.of(
            AuthRateLimitEndpoint.LOGIN,
            AuthRateLimitEndpoint.REFRESH,
            AuthRateLimitEndpoint.LOGOUT)) {
      assertCounter(rateLimitKey(other, RateLimitScope.IP, IP_A), 1, ipPolicy(other).window());
    }
    mockMvc
        .perform(
            delete(endpointUrl(endpoint))
                .with(
                    r -> {
                      r.setRemoteAddr(IP_B);
                      return r;
                    }))
        .andExpect(status().isForbidden());
    assertCounter(rateLimitKey(endpoint, RateLimitScope.IP, IP_B), 1, policy.window());
    assertNoBusinessProcessing();
  }
}
