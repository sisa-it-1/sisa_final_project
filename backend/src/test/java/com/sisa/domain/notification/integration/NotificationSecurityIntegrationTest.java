package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.config.JwtProperties;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class NotificationSecurityIntegrationTest {
  @Autowired private MockMvc mockMvc;
  @Autowired private JwtTokenProvider jwtTokenProvider;

  private static final LocalDateTime BASE_TIME = LocalDateTime.of(2026, 1, 1, 12, 0);

  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;

  private Fixture first;
  private Fixture second;
  private Long anotherRecipient;

  private Long oldest;
  private Long middle;
  private Long newest;
  private Long otherTenant;
  private Long otherRecipient;

  @BeforeEach
  void setUp() {
    first = createFixture();
    second = createFixture();

    anotherRecipient = createUser();
    addMembership(first.tenantId(), anotherRecipient);

    // The same user belongs to two tenants.
    addMembership(second.tenantId(), first.userId());

    oldest = insertNotification(first, first.userId(), "OLDEST", BASE_TIME, null);

    middle =
        insertNotification(
            first, first.userId(), "MIDDLE", BASE_TIME.plusMinutes(1), BASE_TIME.plusMinutes(2));

    newest = insertNotification(first, first.userId(), "NEWEST", BASE_TIME.plusMinutes(2), null);

    otherTenant =
        insertNotification(second, first.userId(), "OTHER_TENANT", BASE_TIME.plusMinutes(3), null);

    otherRecipient =
        insertNotification(
            first, anotherRecipient, "OTHER_RECIPIENT", BASE_TIME.plusMinutes(4), null);

    entityManager.clear();
  }

  private Long insertNotification(
      Fixture fixture,
      Long recipientId,
      String eventKey,
      LocalDateTime createdAt,
      LocalDateTime readAt) {
    jdbc.update(
        """
        INSERT INTO notifications
          (tenant_id, recipient_user_id, assignment_id,
           event_type, event_key, message,
           read_at, created_at, updated_at)
        VALUES (?, ?, ?, 'TASK_ASSIGNED', ?, '通知テスト', ?, ?, ?)
        """,
        fixture.tenantId(),
        recipientId,
        fixture.assignmentId(),
        eventKey,
        readAt,
        createdAt,
        createdAt);

    return lastId();
  }

  private Fixture createFixture() {
    Long userId = createUser();

    jdbc.update(
        """
        INSERT INTO tenants (name, created_at, updated_at)
        VALUES (?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        "notification-" + UUID.randomUUID());

    Long tenantId = lastId();

    addMembership(tenantId, userId);

    Long assignmentId = createAssignment(tenantId, userId);
    Long reportId = createReport(tenantId, assignmentId, userId);

    return new Fixture(tenantId, userId, assignmentId, reportId);
  }

  private Long createUser() {
    jdbc.update(
        """
        INSERT INTO users
          (email, display_name, status, email_verified_at, created_at, updated_at)
        VALUES (?, '通知テスト', 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        UUID.randomUUID() + "@example.com");

    return lastId();
  }

  private void addMembership(Long tenantId, Long userId) {
    jdbc.update(
        """
        INSERT INTO tenant_memberships
          (tenant_id, user_id, role, joined_at, created_at, updated_at)
        VALUES (?, ?, 'HQ_ADMIN',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId);
  }

  private Long createAssignment(Long tenantId, Long userId) {
    jdbc.update(
        """
        INSERT INTO branches (tenant_id, name, created_at, updated_at)
        VALUES (?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        "branch-" + UUID.randomUUID());

    Long branchId = lastId();

    jdbc.update(
        """
        INSERT INTO tasks
          (tenant_id, created_by, title, created_at, updated_at)
        VALUES (?, ?, '通知テスト', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId);

    Long taskId = lastId();

    jdbc.update(
        """
        INSERT INTO task_assignments
          (tenant_id, task_id, branch_id, assigned_by,
           assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        taskId,
        branchId,
        userId);

    return lastId();
  }

  private Long createReport(Long tenantId, Long assignmentId, Long userId) {
    jdbc.update(
        """
        INSERT INTO reports
          (tenant_id, assignment_id, revision_no, submitted_by, memo,
           submitted_at, created_at, updated_at)
        VALUES (?, ?, 1, ?, '報告テスト',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        assignmentId,
        userId);

    return lastId();
  }

  private Long lastId() {
    return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
  }

  private record Fixture(Long tenantId, Long userId, Long assignmentId, Long reportId) {}

  @Autowired
  @Qualifier("jwtEncoder") private JwtEncoder encoder;

  @Autowired
  @Qualifier("jwtDecoder") private JwtDecoder decoder;

  @Autowired private JwtProperties properties;

  private static final String URL = "/api/notifications";

  private String token() {
    return jwtTokenProvider
        .issueAccessToken(
            first.userId(),
            new AccessTokenContext(TenantContext.tenant(first.tenantId()), UUID.randomUUID()))
        .tokenValue();
  }

  private ResultActions listWithToken(String accessToken) throws Exception {
    var request = get(URL);
    if (accessToken != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
    return mockMvc.perform(request);
  }

  private ResultActions readWithToken(String accessToken, String csrfMode) throws Exception {
    var request = patch(URL + "/{id}/read", oldest);
    if (accessToken != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
    if (!csrfMode.equals("missing")) {
      var result = mockMvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
      Cookie csrf = result.getResponse().getCookie("XSRF-TOKEN");
      String value = JsonPath.read(result.getResponse().getContentAsString(), "$.token");
      assertThat(csrf).isNotNull();
      assertThat(value).isNotBlank();
      request
          .cookie(csrf)
          .header("X-XSRF-TOKEN", csrfMode.equals("invalid") ? "invalid-token" : value);
    }
    return mockMvc.perform(request);
  }

  private String accountToken() {
    return jwtTokenProvider
        .issueAccessToken(
            first.userId(), new AccessTokenContext(TenantContext.account(), UUID.randomUUID()))
        .tokenValue();
  }

  private String expiredToken() {
    var past = Instant.now().minus(properties.accessTokenTtl()).minusSeconds(3600);
    var provider =
        new JwtTokenProvider(encoder, decoder, properties, Clock.fixed(past, ZoneOffset.UTC));
    return provider
        .issueAccessToken(
            first.userId(),
            new AccessTokenContext(TenantContext.tenant(first.tenantId()), UUID.randomUUID()))
        .tokenValue();
  }

  private void suspendUser() {
    entityManager.flush();
    assertThat(
            jdbc.update(
                "UPDATE users SET status = 'SUSPENDED', updated_at = CURRENT_TIMESTAMP(6) WHERE id = ?",
                first.userId()))
        .isEqualTo(1);
    entityManager.clear();
  }

  private void rejectRead(String accessToken, String csrfMode, int expected) throws Exception {
    assertThat(persistedReadAt(oldest)).isNull();
    var result = readWithToken(accessToken, csrfMode);
    assertThat(persistedReadAt(oldest)).isNull();
    result.andExpect(status().is(expected));
  }

  private LocalDateTime persistedReadAt(Long id) {
    entityManager.flush();
    entityManager.clear();
    return jdbc.queryForObject(
        "SELECT read_at FROM notifications WHERE id = ?", LocalDateTime.class, id);
  }

  @Test
  void rejectsAnonymousList() throws Exception {
    listWithToken(null)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("SECURITY_UNAUTHORIZED"));
  }

  @Test
  void rejectsAnonymousReadWithCsrf() throws Exception {
    rejectRead(null, "valid", 401);
  }

  @Test
  void rejectsMalformedJwt() throws Exception {
    listWithToken("not-a-jwt").andExpect(status().isUnauthorized());
  }

  @Test
  void rejectsTamperedSignature() throws Exception {
    String[] parts = token().split("\\.");
    assertThat(parts).hasSize(3);
    byte[] signature = Base64.getUrlDecoder().decode(parts[2]);
    signature[0] ^= 1;
    parts[2] = Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
    listWithToken(String.join(".", parts)).andExpect(status().isUnauthorized());
  }

  @Test
  void rejectsExpiredJwt() throws Exception {
    listWithToken(expiredToken()).andExpect(status().isUnauthorized());
  }

  @Test
  void rejectsAccountList() throws Exception {
    listWithToken(accountToken()).andExpect(status().isForbidden());
  }

  @Test
  void rejectsAccountRead() throws Exception {
    rejectRead(accountToken(), "valid", 403);
  }

  @Test
  void rejectsMissingCsrf() throws Exception {
    rejectRead(token(), "missing", 403);
  }

  @Test
  void rejectsInvalidCsrf() throws Exception {
    rejectRead(token(), "invalid", 403);
  }

  @Test
  void rejectsListAfterUserSuspension() throws Exception {
    String accessToken = token();
    listWithToken(accessToken).andExpect(status().isOk());
    suspendUser();
    listWithToken(accessToken).andExpect(status().isUnauthorized());
  }

  @Test
  void rejectsReadAfterUserSuspension() throws Exception {
    String accessToken = token();
    listWithToken(accessToken).andExpect(status().isOk());
    suspendUser();
    rejectRead(accessToken, "valid", 401);
  }

  @Test
  void acceptsTenantJwtAndCsrf() throws Exception {
    String accessToken = token();
    listWithToken(accessToken).andExpect(status().isOk());
    readWithToken(accessToken, "valid").andExpect(status().isOk());
    assertThat(persistedReadAt(oldest)).isNotNull();
  }
}
