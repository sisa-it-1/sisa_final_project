package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DisplayName("JWT認証・会員情報取得API統合テスト")
class JwtAuthenticationIntegrationTest {

  private static final String ME_URL = "/api/auth/me";

  private static final String CSRF_URL = "/api/auth/csrf";

  private static final String LOGIN_URL = "/api/auth/login";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String UPDATED_DISPLAY_NAME = "更新済みユーザー";

  private final List<Long> fixtureUserIds = new ArrayList<>();

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private JwtTokenProvider jwtTokenProvider;

  @Autowired private JwtProperties jwtProperties;

  @Autowired
  @Qualifier("jwtEncoder") private JwtEncoder jwtEncoder;

  @AfterEach
  void cleanUp() {

    for (Long userId : fixtureUserIds) {

      jdbcTemplate.update("DELETE FROM oauth_accounts WHERE user_id = ?", userId);

      jdbcTemplate.update("DELETE FROM local_credentials WHERE user_id = ?", userId);

      jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
    }
  }

  @Test
  @DisplayName("Local認証情報がなくても現在の会員情報を返す")
  void returnsCurrentDatabaseUserWithoutLocalCredential() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    String accessToken = issueAccessToken(user.id());

    Long credentialCount =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM local_credentials WHERE user_id = ?", Long.class, user.id());

    assertThat(credentialCount).isZero();

    assertSuccessfulMe(performMe(accessToken), user, DISPLAY_NAME);

    int updated =
        jdbcTemplate.update(
            """
            UPDATE users
            SET display_name = ?,
                updated_at = CURRENT_TIMESTAMP(6)
            WHERE id = ?
            """,
            UPDATED_DISPLAY_NAME,
            user.id());

    assertThat(updated).isEqualTo(1);

    // 同一Tokenでも現在のDB情報が使用される。
    assertSuccessfulMe(performMe(accessToken), user, UPDATED_DISPLAY_NAME);
  }

  @Test
  @DisplayName("署名が改ざんされたJWTを拒否する")
  void rejectsTamperedSignature() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    String accessToken = issueAccessToken(user.id());

    assertSuccessfulMe(performMe(accessToken), user, DISPLAY_NAME);

    String[] segments = accessToken.split("\\.", -1);

    assertThat(segments).hasSize(3);

    String signature = segments[2];

    char replacement = signature.charAt(0) == 'A' ? 'B' : 'A';

    segments[2] = replacement + signature.substring(1);

    String tamperedToken = String.join(".", segments);

    assertInvalidAccessToken(performMe(tamperedToken));
  }

  @Test
  @DisplayName("Clock Skewを超えて期限切れとなったJWTを拒否する")
  void rejectsExpiredAccessToken() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    Instant expiredAt = now.minus(jwtProperties.clockSkew()).minusSeconds(60);

    Instant issuedAt = expiredAt.minusSeconds(300);

    String expiredToken =
        encodeToken(
            user.id().toString(),
            jwtProperties.issuer(),
            jwtProperties.audience(),
            "access",
            issuedAt,
            expiredAt);

    assertInvalidAccessToken(performMe(expiredToken));
  }

  @ParameterizedTest
  @ValueSource(strings = {"issuer", "audience", "subject", "token_use"})
  @DisplayName("正常な署名でも不正なClaimsを持つJWTを拒否する")
  void rejectsInvalidClaims(String invalidClaim) throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    String issuer = "issuer".equals(invalidClaim) ? "invalid-issuer" : jwtProperties.issuer();

    String audience =
        "audience".equals(invalidClaim) ? "invalid-audience" : jwtProperties.audience();

    String subject = "subject".equals(invalidClaim) ? "0" : user.id().toString();

    String tokenUse = "token_use".equals(invalidClaim) ? "refresh" : "access";

    String accessToken =
        encodeToken(subject, issuer, audience, tokenUse, now, now.plusSeconds(300));

    assertInvalidAccessToken(performMe(accessToken));
  }

  @Test
  @DisplayName("PENDING会員のJWT認証を拒否する")
  void rejectsPendingUser() throws Exception {

    TestUser user = createUser(UserStatus.PENDING);

    String accessToken = issueAccessToken(user.id());

    assertInvalidAccessToken(performMe(accessToken));
  }

  @Test
  @DisplayName("会員停止後は発行済みJWTによる認証を拒否する")
  void rejectsPreviouslyIssuedTokenAfterSuspension() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    String accessToken = issueAccessToken(user.id());

    assertSuccessfulMe(performMe(accessToken), user, DISPLAY_NAME);

    int updated =
        jdbcTemplate.update(
            """
            UPDATE users
            SET status = 'SUSPENDED',
                updated_at = CURRENT_TIMESTAMP(6)
            WHERE id = ?
            """,
            user.id());

    assertThat(updated).isEqualTo(1);

    assertInvalidAccessToken(performMe(accessToken));
  }

  @Test
  @DisplayName("会員削除後は発行済みJWTによる認証を拒否する")
  void rejectsPreviouslyIssuedTokenAfterDeletion() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    String accessToken = issueAccessToken(user.id());

    assertSuccessfulMe(performMe(accessToken), user, DISPLAY_NAME);

    int deleted = jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.id());

    assertThat(deleted).isEqualTo(1);

    assertInvalidAccessToken(performMe(accessToken));
  }

  @Test
  @DisplayName("Authorization Header以外からAccess Tokenを取得しない")
  void rejectsMissingTokenAndAlternativeTokenSources() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    String accessToken = issueAccessToken(user.id());

    assertUnauthenticated(mockMvc.perform(get(ME_URL)));

    assertUnauthenticated(mockMvc.perform(get(ME_URL).param("access_token", accessToken)));

    assertUnauthenticated(
        mockMvc.perform(get(ME_URL).cookie(new Cookie("access_token", accessToken))));

    assertUnauthenticated(mockMvc.perform(get(ME_URL).header("X-Access-Token", accessToken)));
  }

  @Test
  @DisplayName("Sessionを生成せず異なる会員間で認証情報を分離する")
  void isolatesAuthenticationBetweenUsersAndRequests() throws Exception {

    TestUser firstUser = createUser(UserStatus.ACTIVE);

    TestUser secondUser = createUser(UserStatus.ACTIVE);

    String firstToken = issueAccessToken(firstUser.id());

    String secondToken = issueAccessToken(secondUser.id());

    assertSuccessfulMe(performMe(firstToken), firstUser, DISPLAY_NAME);

    assertUnauthenticated(mockMvc.perform(get(ME_URL)));

    assertSuccessfulMe(performMe(secondToken), secondUser, DISPLAY_NAME);

    assertSuccessfulMe(performMe(firstToken), firstUser, DISPLAY_NAME);

    assertUnauthenticated(mockMvc.perform(get(ME_URL)));
  }

  @Test
  @DisplayName("公開APIのJWT除外およびCSRF保護を維持する")
  void preservesPublicEndpointAndCsrfPolicies() throws Exception {

    String invalidAuthorization = "Bearer invalid-token";

    mockMvc
        .perform(get(CSRF_URL).header(HttpHeaders.AUTHORIZATION, invalidAuthorization))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").isNotEmpty())
        .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"));

    mockMvc
        .perform(
            post(LOGIN_URL)
                .header(HttpHeaders.AUTHORIZATION, invalidAuthorization)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "email": "user@example.com",
                      "password": "TestPassword123!"
                    }
                    """))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));
  }

  private TestUser createUser(UserStatus status) {

    String email = "jwt-integration-" + UUID.randomUUID() + "@example.com";

    Timestamp verifiedAt = status == UserStatus.PENDING ? null : Timestamp.from(Instant.now());

    jdbcTemplate.update(
        """
        INSERT INTO users (
            email,
            display_name,
            status,
            email_verified_at,
            created_at,
            updated_at
        )
        VALUES (?, ?, ?, ?,
                CURRENT_TIMESTAMP(6),
                CURRENT_TIMESTAMP(6))
        """,
        email,
        DISPLAY_NAME,
        status.name(),
        verifiedAt);

    Long userId =
        jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);

    assertThat(userId).isNotNull().isPositive();

    fixtureUserIds.add(userId);

    return new TestUser(userId, email);
  }

  private String issueAccessToken(Long userId) {

    return jwtTokenProvider
        .issueAccessToken(
            userId,
            new AccessTokenContext(
                TenantContext.account(), UUID.fromString("550e8400-e29b-41d4-a716-446655440000")))
        .tokenValue();
  }

  private String encodeToken(
      String subject,
      String issuer,
      String audience,
      String tokenUse,
      Instant issuedAt,
      Instant expiresAt) {

    JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();

    JwtClaimsSet claims =
        JwtClaimsSet.builder()
            .issuer(issuer)
            .audience(List.of(audience))
            .subject(subject)
            .issuedAt(issuedAt)
            .expiresAt(expiresAt)
            .id(UUID.randomUUID().toString())
            .claim("token_use", tokenUse)
            .claim("scope", "ACCOUNT")
            .claim("sid", UUID.randomUUID().toString())
            .build();

    return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
  }

  private ResultActions performMe(String accessToken) throws Exception {

    return mockMvc.perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
  }

  private static void assertSuccessfulMe(ResultActions result, TestUser user, String displayName)
      throws Exception {

    result
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.*", hasSize(4)))
        .andExpect(jsonPath("$.userId").value(user.id()))
        .andExpect(jsonPath("$.email").value(user.email()))
        .andExpect(jsonPath("$.displayName").value(displayName))
        .andExpect(jsonPath("$.status").value("ACTIVE"))
        .andExpect(cookie().doesNotExist("JSESSIONID"))
        .andExpect(cookie().doesNotExist("refresh_token"))
        .andExpect(response -> assertThat(response.getRequest().getSession(false)).isNull());
  }

  private static void assertInvalidAccessToken(ResultActions result) throws Exception {

    assertUnauthorized(result, "AUTH_ACCESS_TOKEN_INVALID");
  }

  private static void assertUnauthenticated(ResultActions result) throws Exception {

    assertUnauthorized(result, "SECURITY_UNAUTHORIZED");
  }

  private static void assertUnauthorized(ResultActions result, String errorCode) throws Exception {

    result
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.code").value(errorCode))
        .andExpect(jsonPath("$.instance").value(ME_URL))
        .andExpect(jsonPath("$.userId").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.email").doesNotHaveJsonPath())
        .andExpect(response -> assertThat(response.getRequest().getSession(false)).isNull());
  }

  private record TestUser(Long id, String email) {}

  @ParameterizedTest
  @ValueSource(
      strings = {
        "legacy",
        "missing-scope",
        "missing-sid",
        "missing-tenant-id",
        "account-tenant-id"
      })
  @DisplayName("不正な認証コンテキストのJWTをHTTP 401として拒否する")
  void rejectsInvalidContextAtHttpBoundary(String scenario) throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    JwtClaimsSet.Builder builder =
        JwtClaimsSet.builder()
            .issuer(jwtProperties.issuer())
            .audience(List.of(jwtProperties.audience()))
            .subject(user.id().toString())
            .issuedAt(now)
            .expiresAt(now.plusSeconds(300))
            .id(UUID.randomUUID().toString())
            .claim("token_use", "access")
            .claim("scope", "ACCOUNT")
            .claim("sid", UUID.randomUUID().toString());

    builder.claims(
        claims -> {
          switch (scenario) {
            case "legacy" -> {
              claims.remove("scope");
              claims.remove("sid");
            }

            case "missing-scope" -> claims.remove("scope");

            case "missing-sid" -> claims.remove("sid");

            case "missing-tenant-id" -> claims.put("scope", "TENANT");

            case "account-tenant-id" -> claims.put("tenant_id", "101");

            default -> throw new IllegalArgumentException("Unknown test scenario.");
          }
        });

    JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();

    String token =
        jwtEncoder.encode(JwtEncoderParameters.from(header, builder.build())).getTokenValue();

    assertInvalidAccessToken(performMe(token));
  }
}
