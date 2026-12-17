package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.config.GoogleLoginTestConfiguration;
import com.sisa.domain.auth.config.GoogleLoginTestConfiguration.TestGoogleKeys;
import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.auth.google.GoogleChallengeSecrets;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.repository.LocalCredentialRepository;
import com.sisa.domain.auth.token.RefreshTokenHasher;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(
    properties = {
      "app.auth.google.enabled=true",
      "app.auth.google.client-id=" + GoogleLoginTestConfiguration.CLIENT_ID,
      "app.auth.google.challenge.ttl=5m",
      "app.auth.login.cookie.secure=true",
      "app.auth.rate-limit.google-challenge.ip.max-requests=10000",
      "app.auth.rate-limit.google-login.ip.max-requests=10000"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestcontainersConfiguration.class, GoogleLoginTestConfiguration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@Timeout(60)
@DisplayName("GoogleログインAPI・署名検証・MySQL・Redis統合テスト")
class GoogleLoginIntegrationTest {
  private static final String CHALLENGE_URL = "/api/auth/google/challenge";
  private static final String LOGIN_URL = "/api/auth/google/login";
  private static final String CHALLENGE_COOKIE = "google_auth_challenge";
  private static final String REFRESH_COOKIE = "refresh_token";
  private static final String CHALLENGE_PREFIX = "auth:google:challenge:v1:";
  private static final String REFRESH_PREFIX = "auth:refresh-token:v3:";
  private static final String FAMILY_PREFIX = "auth:refresh-family:v3:";
  private static final String RATE_PREFIX = "auth:rate-limit:";
  private static final List<String> PREFIXES =
      List.of(CHALLENGE_PREFIX, REFRESH_PREFIX, FAMILY_PREFIX, RATE_PREFIX);
  private static final String IP = "192.0.2.151";
  private static final String DISPLAY_NAME = "Googleユーザー";
  private final Set<String> fixtureEmails = new HashSet<>();
  private final Map<String, Set<String>> originalKeys = new HashMap<>();

  @Autowired private MockMvc mockMvc;
  @Autowired private TestGoogleKeys googleKeys;
  @Autowired private GoogleChallengeSecrets secrets;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private StringRedisTemplate redisTemplate;
  @Autowired private UserRepository userRepository;
  @Autowired private LocalCredentialRepository localCredentialRepository;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private JwtTokenProvider jwtTokenProvider;
  @Autowired private RefreshTokenService refreshTokenService;
  @Autowired private RefreshTokenHasher refreshTokenHasher;

  @BeforeEach
  void captureRedisState() {
    PREFIXES.forEach(prefix -> originalKeys.put(prefix, keys(prefix)));
  }

  @AfterEach
  void cleanUp() {
    try {
      for (String prefix : PREFIXES) {
        if (originalKeys.containsKey(prefix)) {
          Set<String> created = newKeys(prefix);
          if (!created.isEmpty()) {
            redisTemplate.delete(created);
          }
        }
      }
    } finally {
      for (String email : fixtureEmails) {
        for (Long id :
            jdbcTemplate.queryForList("SELECT id FROM users WHERE email = ?", Long.class, email)) {
          jdbcTemplate.update("DELETE FROM oauth_accounts WHERE user_id = ?", id);
          jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", id);
          jdbcTemplate.update("DELETE FROM users WHERE id = ?", id);
        }
      }
    }
  }

  @Test
  @DisplayName("Challengeの秘密値をCookieに、Nonceをレスポンスに発行する")
  void issuesActualChallenge() throws Exception {
    Challenge challenge = issueChallenge(issueCsrf());
    String key = challengeKey(challenge);
    assertThat(newKeys(CHALLENGE_PREFIX)).containsExactly(key);
    assertThat(redisTemplate.opsForValue().get(key))
        .contains(secrets.hash(challenge.nonce()))
        .doesNotContain(challenge.nonce(), challenge.cookie().getValue());
    assertThat(redisTemplate.hasKey(CHALLENGE_PREFIX + challenge.cookie().getValue())).isFalse();
    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 300000L);
    assertNoNewSessions();
  }

  @Test
  @DisplayName("正しい署名とNonceで新規Google会員と実際のTokenを発行する")
  void registersAndIssuesActualSession() throws Exception {
    String email = uniqueEmail();
    String subject = uniqueSubject();
    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);
    String credential = googleKeys.signed(subject, email, challenge.nonce());
    SessionTokens session = expectLogin(performLogin(csrf, challenge.cookie(), credential), email);
    assertAccount(session.userId(), email, subject);
    assertStoredSession(session);
    assertThat(redisTemplate.hasKey(challengeKey(challenge))).isFalse();
    assertThat(newKeys(REFRESH_PREFIX)).hasSize(1);
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(1);
    googleKeys.verifyPublicKeyRequest();
  }

  @Test
  @DisplayName("新しいChallengeで再ログインしても同一Subjectの会員を再利用する")
  void reusesExistingAccount() throws Exception {
    String email = uniqueEmail();
    String changedEmail = uniqueEmail();
    String subject = uniqueSubject();
    CsrfPair csrf = issueCsrf();
    Challenge first = issueChallenge(csrf);
    SessionTokens initial =
        expectLogin(
            performLogin(csrf, first.cookie(), googleKeys.signed(subject, email, first.nonce())),
            email);
    var verifiedAt = userRepository.findById(initial.userId()).orElseThrow().getEmailVerifiedAt();
    Challenge second = issueChallenge(csrf);
    SessionTokens next =
        expectLogin(
            performLogin(
                csrf,
                second.cookie(),
                googleKeys.signed(
                    subject,
                    changedEmail,
                    second.nonce(),
                    false,
                    claims -> claims.claim("name", "変更された表示名"))),
            email);
    assertThat(next.userId()).isEqualTo(initial.userId());
    assertAccount(initial.userId(), email, subject);
    assertThat(userRepository.findById(initial.userId()).orElseThrow().getEmailVerifiedAt())
        .isEqualTo(verifiedAt);
    assertThat(userRepository.existsByEmail(changedEmail)).isFalse();
    assertThat(jwtTokenProvider.verifyAccessToken(initial.accessToken()).tokenId())
        .isNotEqualTo(jwtTokenProvider.verifyAccessToken(next.accessToken()).tokenId());
    assertThat(refreshTokenService.verifyRefreshToken(initial.refreshToken()).familyId())
        .isNotEqualTo(refreshTokenService.verifyRefreshToken(next.refreshToken()).familyId());
    assertThat(newKeys(REFRESH_PREFIX)).hasSize(2);
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(2);
    assertThat(newKeys(CHALLENGE_PREFIX)).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(
      value = UserStatus.class,
      names = {"ACTIVE", "PENDING"})
  @DisplayName("Local会員のメールと重複する場合に自動連携しない")
  void rejectsLocalEmailConflict(UserStatus userStatus) throws Exception {
    String email = uniqueEmail();
    String subject = uniqueSubject();
    Long id = createLocalUser(email, userStatus);
    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);
    expectFailure(
        performLogin(
            csrf, challenge.cookie(), googleKeys.signed(subject, email, challenge.nonce())),
        AuthErrorCode.EMAIL_ALREADY_EXISTS);
    assertThat(countUsers(email)).isEqualTo(1);
    assertThat(userRepository.findById(id).orElseThrow().getStatus()).isEqualTo(userStatus);
    assertThat(localCredentialRepository.existsById(id)).isTrue();
    assertThat(countAccounts(subject)).isZero();
    assertThat(redisTemplate.hasKey(challengeKey(challenge))).isFalse();
    assertNoNewSessions();
  }

  @Test
  @DisplayName("Challenge Cookieのない認証リクエストを拒否する")
  void rejectsMissingChallengeCookie() throws Exception {
    String email = uniqueEmail();
    String subject = uniqueSubject();
    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);
    expectFailure(
        performLogin(csrf, null, googleKeys.signed(subject, email, challenge.nonce())),
        AuthErrorCode.GOOGLE_CHALLENGE_INVALID);
    assertThat(redisTemplate.hasKey(challengeKey(challenge))).isTrue();
    assertNoAccountOrSession(email, subject);
  }

  @Test
  @DisplayName("正しい署名でもNonceが一致しない場合は認証しない")
  void rejectsWrongNonce() throws Exception {
    String email = uniqueEmail();
    String subject = uniqueSubject();
    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);
    String wrongNonce = secrets.generate();
    assertThat(wrongNonce.equals(challenge.nonce())).isFalse();
    expectFailure(
        performLogin(csrf, challenge.cookie(), googleKeys.signed(subject, email, wrongNonce)),
        AuthErrorCode.GOOGLE_CHALLENGE_INVALID);
    assertThat(redisTemplate.hasKey(challengeKey(challenge))).isTrue();
    assertNoAccountOrSession(email, subject);
  }

  @Test
  @DisplayName("消費済みChallengeでの再ログインは新しいセッションを発行しない")
  void rejectsReplay() throws Exception {
    String email = uniqueEmail();
    String subject = uniqueSubject();
    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);
    String credential = googleKeys.signed(subject, email, challenge.nonce());
    SessionTokens initial = expectLogin(performLogin(csrf, challenge.cookie(), credential), email);
    Set<String> refreshBefore = keys(REFRESH_PREFIX);
    Set<String> familyBefore = keys(FAMILY_PREFIX);
    expectFailure(
        performLogin(csrf, challenge.cookie(), credential), AuthErrorCode.GOOGLE_CHALLENGE_INVALID);
    assertAccount(initial.userId(), email, subject);
    assertThat(keys(REFRESH_PREFIX)).isEqualTo(refreshBefore);
    assertThat(keys(FAMILY_PREFIX)).isEqualTo(familyBefore);
    assertThat(refreshTokenService.verifyRefreshToken(initial.refreshToken()).userId())
        .isEqualTo(initial.userId());
  }

  @Test
  @DisplayName("異なるRSA秘密鍵で署名されたID Tokenを拒否する")
  void rejectsWrongSignature() throws Exception {
    String email = uniqueEmail();
    String subject = uniqueSubject();
    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);
    expectFailure(
        performLogin(
            csrf,
            challenge.cookie(),
            googleKeys.signed(subject, email, challenge.nonce(), true, claims -> {})),
        AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
    assertThat(redisTemplate.hasKey(challengeKey(challenge))).isTrue();
    assertNoAccountOrSession(email, subject);
  }

  @Test
  @DisplayName("期限切れID Tokenを拒否してChallengeを消費しない")
  void rejectsExpiredToken() throws Exception {
    String email = uniqueEmail();
    String subject = uniqueSubject();
    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);
    expectFailure(
        performLogin(
            csrf, challenge.cookie(), googleKeys.expired(subject, email, challenge.nonce())),
        AuthErrorCode.GOOGLE_ID_TOKEN_INVALID);
    assertThat(redisTemplate.hasKey(challengeKey(challenge))).isTrue();
    assertNoAccountOrSession(email, subject);
  }

  @Test
  @DisplayName("別SubjectのGoogle会員とメールが重複する場合は新規登録しない")
  void rejectsDuplicateGoogleEmail() throws Exception {
    String email = uniqueEmail();
    String subject = uniqueSubject();
    String otherSubject = uniqueSubject();
    CsrfPair csrf = issueCsrf();
    Challenge first = issueChallenge(csrf);
    SessionTokens initial =
        expectLogin(
            performLogin(csrf, first.cookie(), googleKeys.signed(subject, email, first.nonce())),
            email);
    Challenge second = issueChallenge(csrf);
    expectFailure(
        performLogin(csrf, second.cookie(), googleKeys.signed(otherSubject, email, second.nonce())),
        AuthErrorCode.EMAIL_ALREADY_EXISTS);
    assertAccount(initial.userId(), email, subject);
    assertThat(countAccounts(otherSubject)).isZero();
    assertThat(redisTemplate.hasKey(challengeKey(second))).isFalse();
    assertThat(newKeys(REFRESH_PREFIX)).hasSize(1);
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(1);
  }

  @Test
  @DisplayName("異なる実CSRF CookieとHeaderではChallengeを発行しない")
  void rejectsMismatchedCsrf() throws Exception {
    CsrfPair first = issueCsrf();
    CsrfPair second = issueCsrf();
    mockMvc
        .perform(post(CHALLENGE_URL).cookie(first.cookie()).header("X-XSRF-TOKEN", second.token()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(jsonPath("$.nonce").doesNotHaveJsonPath())
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                    .noneMatch(value -> value.startsWith(CHALLENGE_COOKIE + "=")));
    assertThat(newKeys(CHALLENGE_PREFIX)).isEmpty();
    assertNoNewSessions();
  }

  @Test
  @DisplayName("Googleログインから会員情報取得・Token更新・Logoutまで正常に完了する")
  void completesGoogleSessionLifecycle() throws Exception {

    String email = uniqueEmail();
    String subject = uniqueSubject();

    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);

    SessionTokens initial =
        expectLogin(
            performLogin(
                csrf, challenge.cookie(), googleKeys.signed(subject, email, challenge.nonce())),
            email);

    assertStoredSession(initial);
    assertSessionMe(initial, email, DISPLAY_NAME);

    var original = refreshTokenService.verifyRefreshToken(initial.refreshToken());

    SessionTokens rotated = refreshSession(initial, email, DISPLAY_NAME);

    var updated = refreshTokenService.verifyRefreshToken(rotated.refreshToken());

    assertThat(updated.userId()).isEqualTo(initial.userId());
    assertThat(updated.familyId()).isEqualTo(original.familyId());
    assertThat(updated.expiresAt()).isEqualTo(original.expiresAt());

    assertThat(initial.refreshToken().equals(rotated.refreshToken())).isFalse();

    assertThat(jwtTokenProvider.verifyAccessToken(initial.accessToken()).tokenId())
        .isNotEqualTo(jwtTokenProvider.verifyAccessToken(rotated.accessToken()).tokenId());

    assertThat(
            redisTemplate
                .opsForValue()
                .get(REFRESH_PREFIX + refreshTokenHasher.hash(initial.refreshToken())))
        .contains("|USED|");

    assertThat(
            redisTemplate
                .opsForValue()
                .get(REFRESH_PREFIX + refreshTokenHasher.hash(rotated.refreshToken())))
        .contains("|ACTIVE|");

    assertThat(newKeys(REFRESH_PREFIX)).hasSize(2);
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(1);

    assertSessionMe(rotated, email, DISPLAY_NAME);

    logoutSession(rotated);

    assertThat(redisTemplate.opsForValue().get(FAMILY_PREFIX + original.familyId()))
        .contains("|REVOKED|");

    expectFailure(
        performRefreshSession(rotated.refreshToken()), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertAccount(initial.userId(), email, subject);

    assertThat(newKeys(REFRESH_PREFIX)).hasSize(2);
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(1);
  }

  @Test
  @DisplayName("Googleログイン後の旧Refresh Token再利用で対象Familyを失効させる")
  void revokesGoogleSessionFamilyOnRefreshReuse() throws Exception {

    String email = uniqueEmail();
    String subject = uniqueSubject();

    CsrfPair csrf = issueCsrf();
    Challenge challenge = issueChallenge(csrf);

    SessionTokens initial =
        expectLogin(
            performLogin(
                csrf, challenge.cookie(), googleKeys.signed(subject, email, challenge.nonce())),
            email);

    var original = refreshTokenService.verifyRefreshToken(initial.refreshToken());

    SessionTokens rotated = refreshSession(initial, email, DISPLAY_NAME);

    var updated = refreshTokenService.verifyRefreshToken(rotated.refreshToken());

    assertThat(updated.familyId()).isEqualTo(original.familyId());

    assertThat(
            redisTemplate
                .opsForValue()
                .get(REFRESH_PREFIX + refreshTokenHasher.hash(initial.refreshToken())))
        .contains("|USED|");

    expectFailure(
        performRefreshSession(initial.refreshToken()), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(redisTemplate.opsForValue().get(FAMILY_PREFIX + original.familyId()))
        .contains("|REVOKED|");

    expectFailure(
        performRefreshSession(rotated.refreshToken()), AuthErrorCode.REFRESH_TOKEN_INVALID);

    assertThat(newKeys(REFRESH_PREFIX)).hasSize(2);
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(1);

    assertAccount(initial.userId(), email, subject);
  }

  @Test
  @DisplayName("Google連携済みLocal会員の認証セッションは互いに独立している")
  void isolatesGoogleAndLocalLoginSessions() throws Exception {

    String email = uniqueEmail();
    String subject = uniqueSubject();

    String localDisplayName = "Localユーザー";

    Long userId = createLocalUser(email, UserStatus.ACTIVE);

    // 手動連携済み会員のテストデータを作成する。
    jdbcTemplate.update(
        """
        INSERT INTO oauth_accounts (
            user_id,
            provider,
            provider_subject,
            created_at,
            updated_at
        )
        VALUES (?, 'GOOGLE', ?,
                CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
        userId,
        subject);

    CsrfPair googleCsrf = issueCsrf();
    Challenge challenge = issueChallenge(googleCsrf);

    SessionTokens google =
        expectSessionResponse(
            performLogin(
                googleCsrf,
                challenge.cookie(),
                googleKeys.signed(subject, email, challenge.nonce())),
            userId,
            email,
            localDisplayName);

    CsrfPair localCsrf = issueCsrf();

    SessionTokens local =
        expectSessionResponse(
            mockMvc.perform(
                authenticatedPost("/api/auth/login", localCsrf)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "email": "%s",
                          "password": "TestPassword123!"
                        }
                        """
                            .formatted(email))),
            userId,
            email,
            localDisplayName);

    assertStoredSession(google);
    assertStoredSession(local);

    assertThat(google.userId()).isEqualTo(local.userId());

    var googleMetadata = refreshTokenService.verifyRefreshToken(google.refreshToken());

    var localMetadata = refreshTokenService.verifyRefreshToken(local.refreshToken());

    assertThat(googleMetadata.familyId()).isNotEqualTo(localMetadata.familyId());

    assertThat(google.refreshToken().equals(local.refreshToken())).isFalse();

    assertSessionMe(google, email, localDisplayName);
    assertSessionMe(local, email, localDisplayName);

    logoutSession(google);

    assertThat(redisTemplate.opsForValue().get(FAMILY_PREFIX + googleMetadata.familyId()))
        .contains("|REVOKED|");

    assertThat(redisTemplate.opsForValue().get(FAMILY_PREFIX + localMetadata.familyId()))
        .contains("|ACTIVE|");

    expectFailure(
        performRefreshSession(google.refreshToken()), AuthErrorCode.REFRESH_TOKEN_INVALID);

    SessionTokens rotatedLocal = refreshSession(local, email, localDisplayName);

    var rotatedMetadata = refreshTokenService.verifyRefreshToken(rotatedLocal.refreshToken());

    assertThat(rotatedMetadata.familyId()).isEqualTo(localMetadata.familyId());

    assertSessionMe(rotatedLocal, email, localDisplayName);

    assertThat(countUsers(email)).isEqualTo(1);
    assertThat(countAccounts(subject)).isEqualTo(1);
    assertThat(localCredentialRepository.existsById(userId)).isTrue();

    assertThat(newKeys(REFRESH_PREFIX)).hasSize(3);
    assertThat(newKeys(FAMILY_PREFIX)).hasSize(2);
  }

  private void assertSessionMe(SessionTokens tokens, String email, String displayName)
      throws Exception {

    mockMvc
        .perform(
            get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(tokens.userId()))
        .andExpect(jsonPath("$.email").value(email))
        .andExpect(jsonPath("$.displayName").value(displayName))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(result -> assertThat(result.getRequest().getSession(false)).isNull());
  }

  private ResultActions performRefreshSession(String refreshToken) throws Exception {

    CsrfPair csrf = issueCsrf();

    return mockMvc.perform(
        authenticatedPost("/api/auth/refresh", csrf)
            .cookie(new Cookie(REFRESH_COOKIE, refreshToken)));
  }

  private SessionTokens refreshSession(SessionTokens previous, String email, String displayName)
      throws Exception {

    SessionTokens rotated =
        expectSessionResponse(
            performRefreshSession(previous.refreshToken()), previous.userId(), email, displayName);

    assertThat(previous.refreshToken().equals(rotated.refreshToken())).isFalse();

    assertThat(previous.accessToken().equals(rotated.accessToken())).isFalse();

    return rotated;
  }

  private SessionTokens expectSessionResponse(
      ResultActions actions, Long userId, String email, String displayName) throws Exception {

    MvcResult result =
        actions
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.user.userId").value(userId))
            .andExpect(jsonPath("$.user.email").value(email))
            .andExpect(jsonPath("$.user.displayName").value(displayName))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
            .andReturn();

    String json = result.getResponse().getContentAsString();

    String accessToken = JsonPath.read(json, "$.accessToken");

    assertThat((String) JsonPath.read(json, "$.scope")).isEqualTo("ACCOUNT");

    java.util.Map<String, Object> responseBody = JsonPath.read(json, "$");

    assertThat(responseBody)
        .containsKey("tenantId")
        .doesNotContainKeys("tenantContext", "sid", "sessionId", "familyId");

    assertThat(responseBody.get("tenantId")).isNull();

    Number expiresIn = JsonPath.read(json, "$.expiresIn");

    String refreshHeader = cookieHeader(result, REFRESH_COOKIE);

    String refreshToken = cookieValue(refreshHeader, REFRESH_COOKIE);

    assertThat(refreshHeader)
        .contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/api/auth")
        .doesNotContain("Domain=");

    assertThat(expiresIn.longValue()).isBetween(1L, 900L);

    assertThat(refreshToken.matches("[A-Za-z0-9_-]{43}")).isTrue();

    assertThat(json.contains(refreshToken)).isFalse();

    assertThat(accessToken.split("\\.").length).isEqualTo(3);

    assertThat(jwtTokenProvider.verifyAccessToken(accessToken).userId()).isEqualTo(userId);

    assertThat(refreshTokenService.verifyRefreshToken(refreshToken).userId()).isEqualTo(userId);

    return new SessionTokens(userId, accessToken, refreshToken);
  }

  private void logoutSession(SessionTokens tokens) throws Exception {

    CsrfPair csrf = issueCsrf();

    MvcResult result =
        mockMvc
            .perform(
                authenticatedPost("/api/auth/logout", csrf)
                    .cookie(new Cookie(REFRESH_COOKIE, tokens.refreshToken())))
            .andExpect(status().isNoContent())
            .andExpect(content().string(""))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andReturn();

    assertThat(cookieHeader(result, REFRESH_COOKIE))
        .startsWith(REFRESH_COOKIE + "=;")
        .contains("Max-Age=0", "Path=/api/auth", "HttpOnly", "Secure", "SameSite=Lax")
        .doesNotContain("Domain=");

    assertThat(result.getRequest().getSession(false)).isNull();
  }

  private CsrfPair issueCsrf() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/api/auth/csrf"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();
    Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");
    assertThat(cookie).isNotNull();
    return new CsrfPair(
        cookie, JsonPath.read(result.getResponse().getContentAsString(), "$.token"));
  }

  private MockHttpServletRequestBuilder authenticatedPost(String url, CsrfPair csrf) {
    return post(url)
        .with(
            request -> {
              request.setRemoteAddr(IP);
              return request;
            })
        .cookie(csrf.cookie())
        .header("X-XSRF-TOKEN", csrf.token());
  }

  private Challenge issueChallenge(CsrfPair csrf) throws Exception {
    MvcResult result =
        mockMvc
            .perform(authenticatedPost(CHALLENGE_URL, csrf))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.expiresIn").value(300))
            .andExpect(jsonPath("$.nonce").isNotEmpty())
            .andExpect(jsonPath("$.challengeId").doesNotHaveJsonPath())
            .andReturn();
    String nonce = JsonPath.read(result.getResponse().getContentAsString(), "$.nonce");
    String cookieHeader = cookieHeader(result, CHALLENGE_COOKIE);
    String id = cookieValue(cookieHeader, CHALLENGE_COOKIE);
    assertThat(cookieHeader)
        .contains("Path=/api/auth/google", "Max-Age=300", "HttpOnly", "Secure", "SameSite=Lax")
        .doesNotContain("Domain=");
    assertThat(GoogleChallengeSecrets.isValid(id)).isTrue();
    assertThat(GoogleChallengeSecrets.isValid(nonce)).isTrue();
    assertThat(id.equals(nonce)).isFalse();
    assertThat(result.getResponse().getContentAsString().contains(id)).isFalse();
    return new Challenge(new Cookie(CHALLENGE_COOKIE, id), nonce);
  }

  private ResultActions performLogin(CsrfPair csrf, Cookie challenge, String credential)
      throws Exception {
    MockHttpServletRequestBuilder request =
        authenticatedPost(LOGIN_URL, csrf)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"credential\":\"" + credential + "\"}");
    if (challenge != null) {
      request.cookie(challenge);
    }
    return mockMvc.perform(request);
  }

  private SessionTokens expectLogin(ResultActions actions, String email) throws Exception {
    MvcResult result =
        actions
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.user.email").value(email))
            .andExpect(jsonPath("$.user.displayName").value(DISPLAY_NAME))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
            .andReturn();
    String json = result.getResponse().getContentAsString();
    String access = JsonPath.read(json, "$.accessToken");

    assertThat((String) JsonPath.read(json, "$.scope")).isEqualTo("ACCOUNT");

    java.util.Map<String, Object> responseBody = JsonPath.read(json, "$");

    assertThat(responseBody)
        .containsKey("tenantId")
        .doesNotContainKeys("tenantContext", "sid", "sessionId", "familyId");

    assertThat(responseBody.get("tenantId")).isNull();
    Number id = JsonPath.read(json, "$.user.userId");
    Number expires = JsonPath.read(json, "$.expiresIn");
    String refreshHeader = cookieHeader(result, REFRESH_COOKIE);
    String refresh = cookieValue(refreshHeader, REFRESH_COOKIE);
    assertThat(refreshHeader)
        .contains("Path=/api/auth;", "HttpOnly", "Secure", "SameSite=Lax")
        .doesNotContain("Domain=");
    assertThat(refresh.matches("[A-Za-z0-9_-]{43}")).isTrue();
    assertThat(json.contains(refresh)).isFalse();
    assertThat(expires.longValue()).isBetween(1L, 900L);
    assertThat(cookieHeader(result, CHALLENGE_COOKIE))
        .startsWith(CHALLENGE_COOKIE + "=;")
        .contains("Max-Age=0", "Path=/api/auth/google", "HttpOnly", "Secure", "SameSite=Lax");
    return new SessionTokens(id.longValue(), access, refresh);
  }

  private void assertStoredSession(SessionTokens tokens) {
    var access = jwtTokenProvider.verifyAccessToken(tokens.accessToken());
    var refresh = refreshTokenService.verifyRefreshToken(tokens.refreshToken());
    assertThat(access.userId()).isEqualTo(tokens.userId());
    assertThat(refresh.userId()).isEqualTo(tokens.userId());

    assertThat(access.context().sessionId()).isEqualTo(refresh.familyId());

    assertThat(access.context().tenantContext())
        .isEqualTo(TenantContext.account())
        .isEqualTo(refresh.tenantContext());
    assertThat(Duration.between(access.issuedAt(), access.expiresAt()).toSeconds()).isEqualTo(900);
    assertThat(Duration.between(refresh.issuedAt(), refresh.expiresAt()).toSeconds())
        .isEqualTo(604800);
    String hash = refreshTokenHasher.hash(tokens.refreshToken());
    String key = REFRESH_PREFIX + hash;
    String familyKey = FAMILY_PREFIX + refresh.familyId();
    assertThat(redisTemplate.opsForValue().get(key))
        .contains("|ACTIVE|")
        .doesNotContain(tokens.refreshToken());
    assertThat(redisTemplate.opsForValue().get(familyKey))
        .contains("|ACTIVE|", hash)
        .doesNotContain(tokens.refreshToken());
    assertThat(redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)).isPositive();
    assertThat(redisTemplate.getExpire(familyKey, TimeUnit.MILLISECONDS)).isPositive();
    assertThat(redisTemplate.hasKey(REFRESH_PREFIX + tokens.refreshToken())).isFalse();
  }

  private void expectFailure(ResultActions actions, AuthErrorCode error) throws Exception {
    actions
        .andExpect(status().is(error.getStatus().value()))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value(error.getCode()))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.refreshToken").doesNotHaveJsonPath())
        .andExpect(
            result ->
                assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                    .noneMatch(
                        value ->
                            value.startsWith(REFRESH_COOKIE + "=")
                                || value.startsWith(CHALLENGE_COOKIE + "=")));
  }

  private void assertAccount(Long id, String email, String subject) {
    var user = userRepository.findById(id).orElseThrow();
    assertThat(user.getEmail()).isEqualTo(email);
    assertThat(user.getDisplayName()).isEqualTo(DISPLAY_NAME);
    assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
    assertThat(user.getEmailVerifiedAt()).isNotNull();
    assertThat(countUsers(email)).isEqualTo(1);
    assertThat(countAccounts(subject)).isEqualTo(1);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT user_id FROM oauth_accounts WHERE provider = 'GOOGLE' AND provider_subject = ?",
                Long.class,
                subject))
        .isEqualTo(id);
    assertThat(localCredentialRepository.existsById(id)).isFalse();
  }

  private Long createLocalUser(String email, UserStatus status) {
    Timestamp verifiedAt = status == UserStatus.ACTIVE ? Timestamp.from(Instant.now()) : null;
    jdbcTemplate.update(
        """
        INSERT INTO users (email, display_name, status, email_verified_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
        email,
        "Localユーザー",
        status.name(),
        verifiedAt);
    Long id =
        jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    jdbcTemplate.update(
        """
        INSERT INTO local_credentials (user_id, password_hash, created_at, updated_at)
        VALUES (?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
        """,
        id,
        passwordEncoder.encode("TestPassword123!"));
    return id;
  }

  private long countUsers(String email) {
    return jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);
  }

  private long countAccounts(String subject) {
    return jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM oauth_accounts WHERE provider = 'GOOGLE' AND provider_subject = ?",
        Long.class,
        subject);
  }

  private void assertNoAccountOrSession(String email, String subject) {
    assertThat(countUsers(email)).isZero();
    assertThat(countAccounts(subject)).isZero();
    assertNoNewSessions();
  }

  private void assertNoNewSessions() {
    assertThat(newKeys(REFRESH_PREFIX)).isEmpty();
    assertThat(newKeys(FAMILY_PREFIX)).isEmpty();
  }

  private String uniqueEmail() {
    String email = "google-api-" + UUID.randomUUID() + "@gmail.com";
    fixtureEmails.add(email);
    return email;
  }

  private static String uniqueSubject() {
    return "google-api-subject-" + UUID.randomUUID();
  }

  private String challengeKey(Challenge challenge) {
    return CHALLENGE_PREFIX + secrets.hash(challenge.cookie().getValue());
  }

  private Set<String> keys(String prefix) {
    Set<String> found = redisTemplate.keys(prefix + "*");
    return found == null ? new HashSet<>() : new HashSet<>(found);
  }

  private Set<String> newKeys(String prefix) {
    Set<String> found = keys(prefix);
    found.removeAll(originalKeys.get(prefix));
    return found;
  }

  private static String cookieHeader(MvcResult result, String name) {
    return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
        .filter(value -> value.startsWith(name + "="))
        .findFirst()
        .orElseThrow(() -> new AssertionError("Expected Cookie missing: " + name));
  }

  private static String cookieValue(String header, String name) {
    return header.split(";", 2)[0].substring(name.length() + 1);
  }

  private record CsrfPair(Cookie cookie, String token) {
    @Override
    public String toString() {
      return "CsrfPair[REDACTED]";
    }
  }

  private record Challenge(Cookie cookie, String nonce) {
    @Override
    public String toString() {
      return "Challenge[REDACTED]";
    }
  }

  private record SessionTokens(Long userId, String accessToken, String refreshToken) {
    @Override
    public String toString() {
      return "SessionTokens[REDACTED]";
    }
  }
}
