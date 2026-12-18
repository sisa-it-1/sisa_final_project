package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({
  TestcontainersConfiguration.class,
  JwtAuthenticationIntegrationTest.ScopeTestController.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DisplayName("JWT認証・会員情報取得API統合テスト")
class JwtAuthenticationIntegrationTest {

  private static final String ME_URL = "/api/auth/me";

  private static final String CSRF_URL = "/api/auth/csrf";

  private static final String LOGIN_URL = "/api/auth/login";

  private static final String DISPLAY_NAME = "テストユーザー";

  private static final String UPDATED_DISPLAY_NAME = "更新済みユーザー";

  private static final String BRANCH_URL = "/api/__test/tenant-scope/branches/{branchId}";

  private final List<Long> fixtureUserIds = new ArrayList<>();

  private final List<Long> fixtureTenantIds = new ArrayList<>();

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private JwtTokenProvider jwtTokenProvider;

  @Autowired private JwtProperties jwtProperties;

  @Autowired
  @Qualifier("jwtEncoder") private JwtEncoder jwtEncoder;

  @AfterEach
  void cleanUp() {

    // 外部キー制約に従い所属・店舗・会社の順で削除する。
    for (Long tenantId : fixtureTenantIds) {

      jdbcTemplate.update("DELETE FROM branch_memberships WHERE tenant_id = ?", tenantId);

      jdbcTemplate.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenantId);

      jdbcTemplate.update("DELETE FROM branches WHERE tenant_id = ?", tenantId);

      jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenantId);
    }

    fixtureTenantIds.clear();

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

  @Test
  @DisplayName("業務APIへの未認証アクセスを401として拒否する")
  void rejectsAnonymousBusinessRequest() throws Exception {

    mockMvc
        .perform(get(BRANCH_URL, 1L))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
  }

  @Test
  @DisplayName("有効な会社所属があってもACCOUNT JWTでは業務APIを利用できない")
  void rejectsAccountScopeForBusinessApi() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    createTenantMembership(user.id(), tenant.tenantId(), "HQ_ADMIN");

    String accountToken = issueAccessToken(user.id());

    assertScopeForbidden(performBranchGet(accountToken, tenant.branchId()));
  }

  @Test
  @DisplayName("TENANT JWTで選択中の会社の店舗へアクセスできる")
  void allowsTenantScopeForOwnBranch() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    createTenantMembership(user.id(), tenant.tenantId(), "HQ_ADMIN");

    String token = issueTenantAccessToken(user.id(), tenant.tenantId());

    assertBranchAllowed(performBranchGet(token, tenant.branchId()), user, tenant);
  }

  @Test
  @DisplayName("両社のHQ_ADMINでも選択中の会社以外の店舗へアクセスできない")
  void rejectsCrossTenantBranchAccess() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture first = createTenantFixture();

    TenantFixture second = createTenantFixture();

    createTenantMembership(user.id(), first.tenantId(), "HQ_ADMIN");

    createTenantMembership(user.id(), second.tenantId(), "HQ_ADMIN");

    String firstToken = issueTenantAccessToken(user.id(), first.tenantId());

    String secondToken = issueTenantAccessToken(user.id(), second.tenantId());

    assertBranchAllowed(performBranchGet(firstToken, first.branchId()), user, first);

    performBranchGet(firstToken, second.branchId())
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));

    assertBranchAllowed(performBranchGet(secondToken, second.branchId()), user, second);

    performBranchGet(secondToken, first.branchId())
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }

  @Test
  @DisplayName("HeaderやParameterの会社IDでJWT認証コンテキストを上書きできない")
  void ignoresClientSuppliedTenantId() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture first = createTenantFixture();

    TenantFixture second = createTenantFixture();

    createTenantMembership(user.id(), first.tenantId(), "HQ_ADMIN");

    createTenantMembership(user.id(), second.tenantId(), "HQ_ADMIN");

    String token = issueTenantAccessToken(user.id(), first.tenantId());

    assertBranchAllowed(
        mockMvc.perform(
            get(BRANCH_URL, first.branchId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("X-Tenant-Id", second.tenantId().toString())
                .param("tenantId", second.tenantId().toString())),
        user,
        first);

    mockMvc
        .perform(
            get(BRANCH_URL, second.branchId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("X-Tenant-Id", second.tenantId().toString())
                .param("tenantId", second.tenantId().toString()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }

  @Test
  @DisplayName("会社所属解除後は発行済みTENANT JWTによる業務アクセスを拒否する")
  void rejectsBusinessAccessAfterMembershipEnds() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    Long membershipId = createTenantMembership(user.id(), tenant.tenantId(), "HQ_ADMIN");

    String token = issueTenantAccessToken(user.id(), tenant.tenantId());

    assertBranchAllowed(performBranchGet(token, tenant.branchId()), user, tenant);

    assertThat(
            jdbcTemplate.update(
                """
            UPDATE tenant_memberships
            SET status = 'INACTIVE',
                ended_at = CURRENT_TIMESTAMP(6),
                updated_at = CURRENT_TIMESTAMP(6)
            WHERE id = ?
            """,
                membershipId))
        .isEqualTo(1);

    performBranchGet(token, tenant.branchId())
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_MEMBERSHIP_REQUIRED"));

    // 会員単位のAPIは引き続き利用できる。
    assertSuccessfulMe(performMe(token), user, DISPLAY_NAME);
  }

  @Test
  @DisplayName("会社非活性化後は発行済みTENANT JWTによる業務アクセスを拒否する")
  void rejectsBusinessAccessAfterTenantDeactivation() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    createTenantMembership(user.id(), tenant.tenantId(), "HQ_ADMIN");

    String token = issueTenantAccessToken(user.id(), tenant.tenantId());

    assertBranchAllowed(performBranchGet(token, tenant.branchId()), user, tenant);

    assertThat(
            jdbcTemplate.update(
                """
            UPDATE tenants
            SET status = 'INACTIVE',
                updated_at = CURRENT_TIMESTAMP(6)
            WHERE id = ?
            """,
                tenant.tenantId()))
        .isEqualTo(1);

    performBranchGet(token, tenant.branchId())
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }

  @Test
  @DisplayName("TENANT ScopeでもSTAFFは店舗更新権限を持たない")
  void rejectsStaffBranchUpdate() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    Long membershipId = createTenantMembership(user.id(), tenant.tenantId(), "MEMBER");

    createStaffBranchMembership(tenant, membershipId);

    String token = issueTenantAccessToken(user.id(), tenant.tenantId());

    // STAFFの店舗閲覧は許可する。
    assertBranchAllowed(performBranchGet(token, tenant.branchId()), user, tenant);

    // Scopeが正しくても操作権限がなければ拒否する。
    mockMvc
        .perform(
            patchWithRealCsrf(tenant.branchId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_FORBIDDEN"));
  }

  @Test
  @DisplayName("HQ_ADMINは店舗更新権限を持ちCSRF保護も維持される")
  void allowsHqAdminBranchUpdateWithCsrf() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    createTenantMembership(user.id(), tenant.tenantId(), "HQ_ADMIN");

    String token = issueTenantAccessToken(user.id(), tenant.tenantId());

    mockMvc
        .perform(
            patch(BRANCH_URL, tenant.branchId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"));

    assertBranchAllowed(
        mockMvc.perform(
            patchWithRealCsrf(tenant.branchId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)),
        user,
        tenant);
  }

  @Test
  @DisplayName("TENANT JWTでも既存Me APIのレスポンス契約を維持する")
  void preservesMeContractForTenantScope() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    createTenantMembership(user.id(), tenant.tenantId(), "HQ_ADMIN");

    String token = issueTenantAccessToken(user.id(), tenant.tenantId());

    assertSuccessfulMe(performMe(token), user, DISPLAY_NAME);
  }

  @Test
  @DisplayName("TENANT認証情報を後続ACCOUNTおよび未認証リクエストへ引き継がない")
  void isolatesTenantContextAcrossRequests() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    createTenantMembership(user.id(), tenant.tenantId(), "HQ_ADMIN");

    String tenantToken = issueTenantAccessToken(user.id(), tenant.tenantId());

    String accountToken = issueAccessToken(user.id());

    assertBranchAllowed(performBranchGet(tenantToken, tenant.branchId()), user, tenant);

    assertScopeForbidden(performBranchGet(accountToken, tenant.branchId()));

    mockMvc
        .perform(get(BRANCH_URL, tenant.branchId()))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));

    assertBranchAllowed(performBranchGet(tenantToken, tenant.branchId()), user, tenant);
  }

  @Test
  @DisplayName("TENANT JWTの署名改ざんを業務APIでも拒否する")
  void rejectsTamperedTenantJwtOnBusinessApi() throws Exception {

    TestUser user = createUser(UserStatus.ACTIVE);

    TenantFixture tenant = createTenantFixture();

    createTenantMembership(user.id(), tenant.tenantId(), "HQ_ADMIN");

    String token = issueTenantAccessToken(user.id(), tenant.tenantId());

    assertBranchAllowed(performBranchGet(token, tenant.branchId()), user, tenant);

    String[] segments = token.split("\\.", -1);

    String signature = segments[2];

    char replacement = signature.charAt(0) == 'A' ? 'B' : 'A';

    segments[2] = replacement + signature.substring(1);

    String tampered = String.join(".", segments);

    performBranchGet(tampered, tenant.branchId())
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("AUTH_ACCESS_TOKEN_INVALID"))
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
  }

  // ==========================================================
  // Organization integration fixtures.
  // ==========================================================

  private MockHttpServletRequestBuilder patchWithRealCsrf(Long branchId) throws Exception {

    MvcResult result =
        mockMvc
            .perform(get(CSRF_URL))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andExpect(cookie().exists("XSRF-TOKEN"))
            .andReturn();

    Cookie csrfCookie = result.getResponse().getCookie("XSRF-TOKEN");

    String csrfToken = JsonPath.read(result.getResponse().getContentAsString(), "$.token");

    assertThat(csrfCookie).isNotNull();

    assertThat(csrfToken).isNotBlank();

    return patch(BRANCH_URL, branchId).cookie(csrfCookie).header("X-XSRF-TOKEN", csrfToken);
  }

  private TenantFixture createTenantFixture() {

    String name = "scope-tenant-" + UUID.randomUUID();

    assertThat(
            jdbcTemplate.update(
                """
            INSERT INTO tenants (
                name, status, created_at, updated_at
            )
            VALUES (
                ?, 'ACTIVE',
                CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
            )
            """,
                name))
        .isEqualTo(1);

    Long tenantId =
        jdbcTemplate.queryForObject("SELECT id FROM tenants WHERE name = ?", Long.class, name);

    assertThat(tenantId).isNotNull().isPositive();

    fixtureTenantIds.add(tenantId);

    String branchName = "scope-branch-" + UUID.randomUUID();

    assertThat(
            jdbcTemplate.update(
                """
            INSERT INTO branches (
                tenant_id, name, status, created_at, updated_at
            )
            VALUES (
                ?, ?, 'ACTIVE',
                CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
            )
            """,
                tenantId,
                branchName))
        .isEqualTo(1);

    Long branchId =
        jdbcTemplate.queryForObject(
            """
            SELECT id FROM branches
            WHERE tenant_id = ? AND name = ?
            """,
            Long.class,
            tenantId,
            branchName);

    assertThat(branchId).isNotNull().isPositive();

    return new TenantFixture(tenantId, branchId);
  }

  private Long createTenantMembership(Long userId, Long tenantId, String role) {

    assertThat(
            jdbcTemplate.update(
                """
            INSERT INTO tenant_memberships (
                tenant_id, user_id, role, status,
                joined_at, ended_at, created_at, updated_at
            )
            VALUES (
                ?, ?, ?, 'ACTIVE',
                CURRENT_TIMESTAMP(6), NULL,
                CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
            )
            """,
                tenantId,
                userId,
                role))
        .isEqualTo(1);

    Long membershipId =
        jdbcTemplate.queryForObject(
            """
            SELECT id FROM tenant_memberships
            WHERE tenant_id = ? AND user_id = ?
            """,
            Long.class,
            tenantId,
            userId);

    assertThat(membershipId).isNotNull().isPositive();

    return membershipId;
  }

  private void createStaffBranchMembership(TenantFixture tenant, Long membershipId) {

    assertThat(
            jdbcTemplate.update(
                """
            INSERT INTO branch_memberships (
                tenant_id, branch_id, tenant_membership_id,
                role, status,
                assigned_at, unassigned_at,
                created_at, updated_at
            )
            VALUES (
                ?, ?, ?, 'STAFF', 'ACTIVE',
                CURRENT_TIMESTAMP(6), NULL,
                CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
            )
            """,
                tenant.tenantId(),
                tenant.branchId(),
                membershipId))
        .isEqualTo(1);
  }

  private String issueTenantAccessToken(Long userId, Long tenantId) {

    // 会社選択APIの実装前に署名済みJWTを生成するテスト専用Fixture。
    return jwtTokenProvider
        .issueAccessToken(
            userId, new AccessTokenContext(TenantContext.tenant(tenantId), UUID.randomUUID()))
        .tokenValue();
  }

  private ResultActions performBranchGet(String token, Long branchId) throws Exception {

    return mockMvc.perform(
        get(BRANCH_URL, branchId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
  }

  private static void assertBranchAllowed(ResultActions result, TestUser user, TenantFixture tenant)
      throws Exception {

    result
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(user.id()))
        .andExpect(jsonPath("$.scope").value("TENANT"))
        .andExpect(jsonPath("$.tenantId").value(tenant.tenantId().toString()))
        .andExpect(jsonPath("$.branchId").value(tenant.branchId().toString()))
        .andExpect(cookie().doesNotExist("JSESSIONID"))
        .andExpect(response -> assertThat(response.getRequest().getSession(false)).isNull());
  }

  private static void assertScopeForbidden(ResultActions result) throws Exception {

    result
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("SECURITY_ACCESS_DENIED"))
        .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
  }

  private record TenantFixture(Long tenantId, Long branchId) {}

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

  @TestComponent
  @RestController
  static class ScopeTestController {

    private final MembershipAccess membershipAccess;

    ScopeTestController(MembershipAccess membershipAccess) {

      this.membershipAccess = membershipAccess;
    }

    @GetMapping(BRANCH_URL)
    public Map<String, Object> viewBranch(
        @AuthenticationPrincipal AuthenticatedUser principal,
        @PathVariable("branchId") Long branchId) {

      return authorize(principal, branchId, BranchAction.VIEW_BRANCH);
    }

    @PatchMapping(BRANCH_URL)
    public Map<String, Object> updateBranch(
        @AuthenticationPrincipal AuthenticatedUser principal,
        @PathVariable("branchId") Long branchId) {

      // 認可のみ検証し実際の店舗データは更新しない。
      return authorize(principal, branchId, BranchAction.UPDATE_BRANCH);
    }

    private Map<String, Object> authorize(
        AuthenticatedUser principal, Long branchId, BranchAction action) {

      Long tenantId = principal.requireTenantId();

      membershipAccess.requireBranch(principal.userId(), tenantId, branchId, action);

      return Map.of(
          "userId", principal.userId(),
          "scope", principal.scope().name(),
          "tenantId", tenantId.toString(),
          "branchId", branchId.toString());
    }
  }
}
