package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.entity.LocalCredential;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.ratelimit.AuthRateLimitEndpoint;
import com.sisa.domain.auth.ratelimit.RateLimitIdentifierHasher;
import com.sisa.domain.auth.ratelimit.RateLimitScope;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.auth.token.VerifiedRefreshTokenV3;
import com.sisa.domain.auth.verification.VerificationCodeHasher;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.mail.internet.MimeMessage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestcontainersConfiguration.class, SignupIntegrationTest.MailpitConfiguration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("会員登録・メール認証連携統合テスト")
class SignupIntegrationTest {

  private static final String SIGNUP_URL = "/api/auth/signup";

  private static final String VERIFY_EMAIL_URL = "/api/auth/verify-email";

  private static final String RESEND_URL = "/api/auth/resend-verification-code";

  private static final String MAILPIT_IMAGE = "ghcr.io/axllent/mailpit:v1.33.1";

  private static final int SMTP_PORT = 1025;

  private static final int HTTP_PORT = 8025;

  private static final String RAW_PASSWORD = "TestPassword123!";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String MAIL_FROM = "no-reply@example.com";

  private static final String REDIS_KEY_PREFIX = "auth:email-verification:";

  private static final String COOLDOWN_KEY_PREFIX = "auth:email-verification:cooldown:";

  private static final String RESEND_COUNT_KEY_PREFIX = "auth:email-verification:resend-count:";

  private static final String MAIL_SUBJECT = "【Tsunagu-Work】メールアドレス認証コード";

  private static final Pattern VERIFICATION_CODE_PATTERN = Pattern.compile("認証コード：([0-9]{6})");

  private static final String LOGIN_URL = "/api/auth/login";

  private static final String ME_URL = "/api/auth/me";

  private static final String LOGIN_IP = "192.0.2.121";

  private static final String RATE_LIMIT_KEY_PREFIX = "auth:rate-limit:";

  private static final String REFRESH_TOKEN_KEY_PREFIX = "auth:refresh-token:v3:";

  private static final String REFRESH_FAMILY_KEY_PREFIX = "auth:refresh-family:v3:";

  private final String email = "signup-integration-" + UUID.randomUUID() + "@example.com";

  private final HttpClient httpClient =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  @Autowired private MockMvc mockMvc;

  @Autowired private UserRepository userRepository;

  @Autowired private LocalCredentialRepository localCredentialRepository;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired private VerificationCodeHasher codeHasher;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired
  @Qualifier("signupMailpit") private GenericContainer<?> mailpit;

  @Autowired private JwtTokenProvider jwtTokenProvider;

  @Autowired private RefreshTokenService refreshTokenService;

  @Autowired private RefreshTokenHasher refreshTokenHasher;

  @Autowired private RateLimitIdentifierHasher identifierHasher;

  private String issuedRefreshToken;

  private UUID issuedRefreshFamilyId;

  @MockitoSpyBean private PasswordEncoder passwordEncoder;

  @MockitoSpyBean private JavaMailSender javaMailSender;

  @AfterEach
  void cleanUp() {

    try {

      try {

        if (issuedRefreshToken != null) {

          try {

            refreshTokenService.revokeRefreshToken(issuedRefreshToken);

          } finally {

            redisTemplate.delete(
                REFRESH_TOKEN_KEY_PREFIX + refreshTokenHasher.hash(issuedRefreshToken));

            if (issuedRefreshFamilyId != null) {

              redisTemplate.delete(REFRESH_FAMILY_KEY_PREFIX + issuedRefreshFamilyId);
            }
          }
        }

        String emailLimitKey =
            RATE_LIMIT_KEY_PREFIX
                + "email:login:"
                + identifierHasher.hash(AuthRateLimitEndpoint.LOGIN, RateLimitScope.EMAIL, email);

        String ipLimitKey =
            RATE_LIMIT_KEY_PREFIX
                + "ip:login:"
                + identifierHasher.hash(AuthRateLimitEndpoint.LOGIN, RateLimitScope.IP, LOGIN_IP);

        redisTemplate.delete(List.of(emailLimitKey, ipLimitKey));

      } finally {

        userRepository
            .findByEmail(email)
            .ifPresent(
                user -> {
                  Long userId = user.getId();

                  redisTemplate.delete(
                      List.of(
                          createRedisKey(userId),
                          COOLDOWN_KEY_PREFIX + userId,
                          RESEND_COUNT_KEY_PREFIX + userId));

                  jdbcTemplate.update("DELETE FROM oauth_accounts WHERE user_id = ?", userId);

                  jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", userId);

                  jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
                });
      }

    } finally {

      httpClient.close();
    }
  }

  @Test
  @DisplayName("会員登録後に認証情報がRedisに保存され認証メールが送信される")
  void signsUpAndSendsActualVerificationEmail() throws Exception {

    String responseJson =
        performSignup(email.toUpperCase(Locale.ROOT))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.email").value(email))
            .andExpect(jsonPath("$.displayName").value(DISPLAY_NAME))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.verificationDeliveryStatus").value("SENT"))
            .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.verificationCode").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.code").doesNotHaveJsonPath())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);

    Number responseUserId = JsonPath.read(responseJson, "$.userId");

    long userId = responseUserId.longValue();

    assertPendingUserAndCredential(userId);

    String key = createRedisKey(userId);

    Map<Object, Object> verificationData = redisTemplate.opsForHash().entries(key);

    assertThat(verificationData).hasSize(2).containsEntry("attempts", "0");

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(280_000L, 300_000L);

    List<ReceivedMail> receivedMails = awaitReceivedMails();

    assertThat(receivedMails).hasSize(1);

    ReceivedMail receivedMail = receivedMails.getFirst();

    assertThat(receivedMail.from()).isEqualTo(MAIL_FROM);

    assertThat(receivedMail.recipients()).containsExactly(email);

    assertThat(receivedMail.subject()).isEqualTo(MAIL_SUBJECT);

    assertThat(receivedMail.body())
        .contains("Tsunagu-Work")
        .contains("有効期限：発行から5分間")
        .contains("認証コードは第三者に共有しないでください。");

    String verificationCode = extractVerificationCode(receivedMail.body());

    assertThat(verificationCode).matches("[0-9]{6}");

    String expectedHash = codeHasher.hash(userId, verificationCode);

    assertThat(verificationData).containsEntry("codeHash", expectedHash);

    assertThat(verificationData.values()).doesNotContain(verificationCode);
  }

  @Test
  @DisplayName("重複会員登録時に認証コードの再発行およびメールの再送信を行わない")
  void doesNotSendDuplicateVerificationEmail() throws Exception {

    performSignup(email)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("SENT"));

    User user = userRepository.findByEmail(email).orElseThrow();

    String key = createRedisKey(user.getId());

    Map<Object, Object> originalVerificationData = redisTemplate.opsForHash().entries(key);

    Long originalTtl = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);

    List<ReceivedMail> originalMails = awaitReceivedMails();

    assertThat(originalMails).hasSize(1);

    performSignup(email.toUpperCase(Locale.ROOT))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("AUTH_EMAIL_ALREADY_EXISTS"));

    assertThat(countUsers()).isEqualTo(1L);

    assertThat(countLocalCredentials()).isEqualTo(1L);

    assertThat(redisTemplate.opsForHash().entries(key)).isEqualTo(originalVerificationData);

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(originalTtl);

    List<ReceivedMail> currentMails = findReceivedMails();

    assertThat(currentMails)
        .extracting(ReceivedMail::id)
        .containsExactly(originalMails.getFirst().id());
  }

  @Test
  @DisplayName("DB保存に失敗した場合は認証コード発行とメール送信を行わない")
  void doesNotIssueCodeOrSendEmailWhenDatabaseRollsBack() throws Exception {

    Set<String> originalKeys = redisTemplate.keys(REDIS_KEY_PREFIX + "*");

    // password_hashのVARCHAR(255)制約に意図的に違反する。
    doReturn("x".repeat(256)).when(passwordEncoder).encode(RAW_PASSWORD);

    performSignup(email)
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_SERVER_ERROR"));

    assertThat(userRepository.existsByEmail(email)).isFalse();

    assertThat(countUsers()).isZero();

    assertThat(countLocalCredentials()).isZero();

    assertThat(redisTemplate.keys(REDIS_KEY_PREFIX + "*")).isEqualTo(originalKeys);

    assertThat(findReceivedMails()).isEmpty();
  }

  @Test
  @DisplayName("メール送信障害が発生しても会員情報とRedis認証情報は維持される")
  void preservesUserAndVerificationCodeWhenMailSendingFails() throws Exception {

    doThrow(new MailSendException("Simulated SMTP failure."))
        .when(javaMailSender)
        .send(any(MimeMessage.class));

    performSignup(email)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("NOT_CONFIRMED"))
        .andExpect(jsonPath("$.verificationCode").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath());

    User user = userRepository.findByEmail(email).orElseThrow();

    assertPendingUserAndCredential(user.getId());

    String key = createRedisKey(user.getId());

    Map<Object, Object> verificationData = redisTemplate.opsForHash().entries(key);

    assertThat(verificationData).hasSize(2).containsEntry("attempts", "0");

    assertThat(verificationData.get("codeHash"))
        .isInstanceOfSatisfying(String.class, hash -> assertThat(hash).matches("[0-9a-f]{64}"));

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 300_000L);

    assertThat(findReceivedMails()).isEmpty();
  }

  @Test
  @DisplayName("会員登録からメール認証およびログインまで正常に実行できる")
  void completesSignupAndEmailVerification() throws Exception {

    performSignup(email)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("SENT"));

    User pendingUser = userRepository.findByEmail(email).orElseThrow();

    long userId = pendingUser.getId();

    assertPendingUserAndCredential(userId);

    String key = createRedisKey(userId);

    assertThat(redisTemplate.hasKey(key)).isTrue();

    List<ReceivedMail> receivedMails = awaitReceivedMails();

    assertThat(receivedMails).hasSize(1);

    ReceivedMail receivedMail = receivedMails.getFirst();

    assertThat(receivedMail.recipients()).containsExactly(email);

    assertThat(receivedMail.subject()).isEqualTo(MAIL_SUBJECT);

    String verificationCode = extractVerificationCode(receivedMail.body());

    assertThat(verificationCode).matches("[0-9]{6}");

    assertThat(redisTemplate.opsForHash().get(key, "codeHash"))
        .isEqualTo(codeHasher.hash(userId, verificationCode));

    performEmailVerification(verificationCode)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(userId))
        .andExpect(jsonPath("$.email").value(email))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.emailVerifiedAt").isNotEmpty())
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.code").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath());

    User activeUser = userRepository.findById(userId).orElseThrow();

    assertThat(activeUser.getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(activeUser.getEmailVerifiedAt()).isNotNull();

    assertThat(redisTemplate.hasKey(key)).isFalse();

    LocalCredential credential = localCredentialRepository.findById(userId).orElseThrow();

    assertThat(passwordEncoder.matches(RAW_PASSWORD, credential.getPasswordHash())).isTrue();

    LocalDateTime originalVerifiedAt = activeUser.getEmailVerifiedAt();

    performEmailVerification(verificationCode)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("AUTH_EMAIL_VERIFICATION_FAILED"));

    User verifiedUser = userRepository.findById(userId).orElseThrow();

    assertThat(verifiedUser.getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(verifiedUser.getEmailVerifiedAt()).isEqualTo(originalVerifiedAt);

    assertThat(countUsers()).isEqualTo(1L);

    assertThat(countLocalCredentials()).isEqualTo(1L);

    assertThat(findReceivedMails()).extracting(ReceivedMail::id).containsExactly(receivedMail.id());

    // メール認証完了後に実際のログイン処理を検証する。
    assertSuccessfulLogin(userId);

    User loggedInUser = userRepository.findById(userId).orElseThrow();

    assertThat(loggedInUser.getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(loggedInUser.getEmailVerifiedAt()).isEqualTo(originalVerifiedAt);

    assertThat(countUsers()).isEqualTo(1L);

    assertThat(countLocalCredentials()).isEqualTo(1L);
  }

  @Test
  @DisplayName("会員登録から認証コード再発行およびメール認証完了まで正常に実行できる")
  void completesSignupResendAndEmailVerification() throws Exception {

    performSignup(email)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("SENT"));

    User pendingUser = userRepository.findByEmail(email).orElseThrow();

    long userId = pendingUser.getId();

    assertPendingUserAndCredential(userId);

    String key = createRedisKey(userId);

    String cooldownKey = COOLDOWN_KEY_PREFIX + userId;

    String countKey = RESEND_COUNT_KEY_PREFIX + userId;

    List<ReceivedMail> initialMails = awaitReceivedMails();

    assertThat(initialMails).hasSize(1);

    ReceivedMail initialMail = initialMails.getFirst();

    String initialCode = extractVerificationCode(initialMail.body());

    assertThat(redisTemplate.opsForHash().get(key, "codeHash"))
        .isEqualTo(codeHasher.hash(userId, initialCode));

    // 初回発行直後の再発行を拒否する。
    performResendVerification()
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_RESEND_COOLDOWN"));

    assertThat(findReceivedMails()).extracting(ReceivedMail::id).containsExactly(initialMail.id());

    assertThat(redisTemplate.hasKey(countKey)).isFalse();

    // 再発行可能な状態を再現する。
    redisTemplate.delete(cooldownKey);

    performResendVerification()
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(userId))
        .andExpect(jsonPath("$.email").value(email))
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("SENT"))
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.code").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.verificationCode").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath());

    List<ReceivedMail> receivedMails = awaitReceivedMails(2);

    assertThat(receivedMails).hasSize(2);

    List<ReceivedMail> newMails =
        receivedMails.stream().filter(mail -> !mail.id().equals(initialMail.id())).toList();

    assertThat(newMails).hasSize(1);

    ReceivedMail resentMail = newMails.getFirst();

    assertThat(resentMail.from()).isEqualTo(MAIL_FROM);

    assertThat(resentMail.recipients()).containsExactly(email);

    assertThat(resentMail.subject()).isEqualTo(MAIL_SUBJECT);

    String newCode = extractVerificationCode(resentMail.body());

    assertThat(newCode).matches("[0-9]{6}").isNotEqualTo(initialCode);

    assertThat(redisTemplate.opsForHash().entries(key))
        .hasSize(2)
        .containsEntry("codeHash", codeHasher.hash(userId, newCode))
        .containsEntry("attempts", "0");

    assertThat(redisTemplate.opsForValue().get(countKey)).isEqualTo("1");

    assertPendingUserAndCredential(userId);

    // 旧認証コードは使用できない。
    performEmailVerification(initialCode)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_CODE_INVALID"));

    // 新しい認証コードで会員を有効化する。
    performEmailVerification(newCode)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(userId))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.emailVerifiedAt").isNotEmpty());

    User activeUser = userRepository.findById(userId).orElseThrow();

    assertThat(activeUser.getStatus()).isEqualTo(UserStatus.ACTIVE);

    assertThat(activeUser.getEmailVerifiedAt()).isNotNull();

    assertThat(redisTemplate.hasKey(key)).isFalse();

    // ACTIVE会員は再発行できない。
    performResendVerification()
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_RESEND_FAILED"));

    assertThat(findReceivedMails())
        .extracting(ReceivedMail::id)
        .containsExactlyInAnyOrder(initialMail.id(), resentMail.id());

    assertThat(countUsers()).isEqualTo(1L);

    assertThat(countLocalCredentials()).isEqualTo(1L);
  }

  private void assertSuccessfulLogin(long userId) throws Exception {

    String request =
        """
        {
          "email": "%s",
          "password": "%s"
        }
        """
            .formatted(email, RAW_PASSWORD);

    MvcResult result =
        mockMvc
            .perform(
                post(LOGIN_URL)
                    .with(
                        servletRequest -> {
                          servletRequest.setRemoteAddr(LOGIN_IP);

                          return servletRequest;
                        })
                    .with(csrf().asHeader())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(request))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.expiresIn").isNumber())
            .andExpect(jsonPath("$.user.userId").value(userId))
            .andExpect(jsonPath("$.user.email").value(email))
            .andExpect(jsonPath("$.user.displayName").value(DISPLAY_NAME))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
            .andReturn();

    String responseJson = result.getResponse().getContentAsString();

    String refreshCookie =
        result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
            .filter(value -> value.startsWith("refresh_token="))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Refresh Token Cookie was not issued."));

    String cookieValue = refreshCookie.split(";", 2)[0];

    issuedRefreshToken = cookieValue.substring("refresh_token=".length());

    String accessToken = JsonPath.read(responseJson, "$.accessToken");

    Number expiresIn = JsonPath.read(responseJson, "$.expiresIn");

    assertThat(expiresIn.longValue()).isPositive().isLessThanOrEqualTo(900L);

    assertThat(issuedRefreshToken.matches("[A-Za-z0-9_-]{43}")).isTrue();

    assertThat(responseJson.contains(issuedRefreshToken)).isFalse();

    List<String> cookieAttributes = List.of(refreshCookie.split(";\\s*"));

    assertThat(cookieAttributes.subList(1, cookieAttributes.size()))
        .contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/api/auth");

    VerifiedAccessToken verifiedAccessToken = jwtTokenProvider.verifyAccessToken(accessToken);

    VerifiedRefreshTokenV3 verifiedRefreshToken =
        refreshTokenService.verifyRefreshToken(issuedRefreshToken);

    issuedRefreshFamilyId = verifiedRefreshToken.familyId();

    assertThat(verifiedAccessToken.userId()).isEqualTo(userId);

    assertThat(verifiedAccessToken.tokenId()).isNotBlank();

    assertThat(verifiedRefreshToken.userId()).isEqualTo(userId);

    assertThat(verifiedRefreshToken.familyId()).isNotNull();

    String tokenHash = refreshTokenHasher.hash(issuedRefreshToken);

    String refreshTokenKey = REFRESH_TOKEN_KEY_PREFIX + tokenHash;

    String familyKey = REFRESH_FAMILY_KEY_PREFIX + issuedRefreshFamilyId;

    assertThat(redisTemplate.hasKey(refreshTokenKey)).isTrue();

    assertThat(redisTemplate.hasKey(familyKey)).isTrue();

    assertThat(redisTemplate.opsForValue().get(familyKey))
        .isNotNull()
        .contains("|ACTIVE|")
        .doesNotContain(issuedRefreshToken);

    // ログインAPIで発行されたAccess Tokenによる認証を検証する。
    mockMvc
        .perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.*", hasSize(4)))
        .andExpect(jsonPath("$.userId").value(userId))
        .andExpect(jsonPath("$.email").value(email))
        .andExpect(jsonPath("$.displayName").value(DISPLAY_NAME))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(jsonPath("$.password").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath());

    // Refresh TokenをAccess Tokenとして使用することはできない。
    mockMvc
        .perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + issuedRefreshToken))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        .andExpect(jsonPath("$.code").value("AUTH_ACCESS_TOKEN_INVALID"));

    // 前のリクエストの認証情報は引き継がれない。
    mockMvc
        .perform(get(ME_URL))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  private ResultActions performSignup(String requestedEmail) throws Exception {

    String request =
        """
        {
          "email": "%s",
          "password": "%s",
          "displayName": "%s"
        }
        """
            .formatted(requestedEmail, RAW_PASSWORD, DISPLAY_NAME);

    return mockMvc.perform(
        post(SIGNUP_URL)
            .with(csrf().asHeader())
            .contentType(MediaType.APPLICATION_JSON)
            .content(request));
  }

  private ResultActions performResendVerification() throws Exception {

    String request =
        """
        {
          "email": "%s",
          "password": "%s"
        }
        """
            .formatted(email, RAW_PASSWORD);

    return mockMvc.perform(
        post(RESEND_URL)
            .with(csrf().asHeader())
            .contentType(MediaType.APPLICATION_JSON)
            .content(request));
  }

  @Test
  @DisplayName("再発行メール送信障害時も新しい認証情報と回数制限を維持する")
  void preservesResendStateWhenSmtpFails() throws Exception {

    performSignup(email)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("SENT"));

    User user = userRepository.findByEmail(email).orElseThrow();

    long userId = user.getId();

    String key = createRedisKey(userId);

    String cooldownKey = COOLDOWN_KEY_PREFIX + userId;

    String countKey = RESEND_COUNT_KEY_PREFIX + userId;

    List<ReceivedMail> originalMails = awaitReceivedMails();

    assertThat(originalMails).hasSize(1);

    ReceivedMail originalMail = originalMails.getFirst();

    String initialCode = extractVerificationCode(originalMail.body());

    String initialHash = codeHasher.hash(userId, initialCode);

    redisTemplate.delete(cooldownKey);

    org.mockito.Mockito.doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

              throw new MailSendException("Simulated resend SMTP failure.");
            })
        .when(javaMailSender)
        .send(any(MimeMessage.class));

    performResendVerification()
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(userId))
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.verificationDeliveryStatus").value("NOT_CONFIRMED"))
        .andExpect(jsonPath("$.verificationCode").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.codeHash").doesNotHaveJsonPath());

    assertPendingUserAndCredential(userId);

    Map<Object, Object> verificationData = redisTemplate.opsForHash().entries(key);

    assertThat(verificationData).hasSize(2).containsEntry("attempts", "0");

    assertThat(verificationData.get("codeHash"))
        .isInstanceOfSatisfying(
            String.class,
            hash -> assertThat(hash).matches("[0-9a-f]{64}").isNotEqualTo(initialHash));

    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(300_000L);

    assertThat(redisTemplate.opsForValue().get(countKey)).isEqualTo("1");

    assertThat(redisTemplate.getExpire(countKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(3_600_000L);

    assertThat(redisTemplate.opsForValue().get(cooldownKey)).isEqualTo("1");

    assertThat(redisTemplate.getExpire(cooldownKey, TimeUnit.MILLISECONDS))
        .isPositive()
        .isLessThanOrEqualTo(60_000L);

    // SMTP障害が発生しても再発行間隔制限は維持される。
    performResendVerification()
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_RESEND_COOLDOWN"));

    // SMTP障害が発生しても旧コードは無効である。
    performEmailVerification(initialCode)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("AUTH_VERIFICATION_CODE_INVALID"));

    assertThat(findReceivedMails()).extracting(ReceivedMail::id).containsExactly(originalMail.id());

    assertPendingUserAndCredential(userId);
  }

  private ResultActions performEmailVerification(String verificationCode) throws Exception {

    String request =
        """
        {
          "email": "%s",
          "password": "%s",
          "code": "%s"
        }
        """
            .formatted(email, RAW_PASSWORD, verificationCode);

    return mockMvc.perform(
        post(VERIFY_EMAIL_URL)
            .with(csrf().asHeader())
            .contentType(MediaType.APPLICATION_JSON)
            .content(request));
  }

  private void assertPendingUserAndCredential(long userId) {

    User user = userRepository.findById(userId).orElseThrow();

    assertThat(user.getEmail()).isEqualTo(email);

    assertThat(user.getDisplayName()).isEqualTo(DISPLAY_NAME);

    assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);

    assertThat(user.getEmailVerifiedAt()).isNull();

    LocalCredential credential = localCredentialRepository.findById(userId).orElseThrow();

    assertThat(credential.getUserId()).isEqualTo(userId);

    assertThat(credential.getPasswordHash()).startsWith("{bcrypt}").isNotEqualTo(RAW_PASSWORD);

    assertThat(passwordEncoder.matches(RAW_PASSWORD, credential.getPasswordHash())).isTrue();

    assertThat(countUsers()).isEqualTo(1L);

    assertThat(countLocalCredentials()).isEqualTo(1L);
  }

  private List<ReceivedMail> awaitReceivedMails() throws Exception {

    return awaitReceivedMails(1);
  }

  private List<ReceivedMail> awaitReceivedMails(int expectedCount) throws Exception {

    long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();

    while (System.nanoTime() < deadline) {

      List<ReceivedMail> receivedMails = findReceivedMails();

      if (receivedMails.size() >= expectedCount) {

        return receivedMails;
      }

      Thread.sleep(200);
    }

    throw new AssertionError("Expected verification emails were not received by Mailpit.");
  }

  private List<ReceivedMail> findReceivedMails() throws Exception {

    String response = getMailpitResponse("/api/v1/messages");

    List<String> messageIds = JsonPath.read(response, "$.messages[*].ID");

    List<ReceivedMail> receivedMails = new ArrayList<>();

    for (String messageId : messageIds) {

      String messageJson = getMailpitResponse("/api/v1/message/" + messageId);

      List<String> recipients = JsonPath.read(messageJson, "$.To[*].Address");

      if (!recipients.contains(email)) {

        continue;
      }

      String from = JsonPath.read(messageJson, "$.From.Address");

      String subject = JsonPath.read(messageJson, "$.Subject");

      String body = JsonPath.read(messageJson, "$.Text");

      receivedMails.add(new ReceivedMail(messageId, from, recipients, subject, body));
    }

    return receivedMails;
  }

  private String getMailpitResponse(String path) throws Exception {

    URI uri =
        new URI(
            "http", null, mailpit.getHost(), mailpit.getMappedPort(HTTP_PORT), path, null, null);

    HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).GET().build();

    HttpResponse<String> response =
        httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

    assertThat(response.statusCode()).isEqualTo(200);

    return response.body();
  }

  private String extractVerificationCode(String body) {

    Matcher matcher = VERIFICATION_CODE_PATTERN.matcher(body);

    if (!matcher.find()) {

      throw new AssertionError("Verification code was not found in the email.");
    }

    return matcher.group(1);
  }

  private static String createRedisKey(long userId) {

    return REDIS_KEY_PREFIX + userId;
  }

  private long countUsers() {

    return jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);
  }

  private long countLocalCredentials() {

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

  private record ReceivedMail(
      String id, String from, List<String> recipients, String subject, String body) {}

  @TestConfiguration(proxyBeanMethods = false)
  static class MailpitConfiguration {

    @Bean
    GenericContainer<?> signupMailpit() {

      return new GenericContainer<>(DockerImageName.parse(MAILPIT_IMAGE))
          .withExposedPorts(SMTP_PORT, HTTP_PORT)
          .waitingFor(Wait.forHttp("/readyz").forPort(HTTP_PORT).forStatusCode(200))
          .withStartupTimeout(Duration.ofSeconds(60));
    }

    @Bean
    DynamicPropertyRegistrar mailpitProperties(
        @Qualifier("signupMailpit") GenericContainer<?> mailpit) {

      return registry -> {
        registry.add("spring.mail.host", mailpit::getHost);

        registry.add("spring.mail.port", () -> mailpit.getMappedPort(SMTP_PORT));
      };
    }
  }
}
