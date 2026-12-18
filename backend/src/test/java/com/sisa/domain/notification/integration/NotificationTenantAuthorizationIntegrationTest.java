package com.sisa.domain.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class NotificationTenantAuthorizationIntegrationTest {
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

  private static final String URL = "/api/notifications";

  private String token() {
    return jwtTokenProvider
        .issueAccessToken(
            first.userId(),
            new AccessTokenContext(TenantContext.tenant(first.tenantId()), UUID.randomUUID()))
        .tokenValue();
  }

  private MockHttpServletRequestBuilder list() {
    return get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + token());
  }

  private ResultActions read(Long id, String accessToken) throws Exception {
    var result = mockMvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
    Cookie csrf = result.getResponse().getCookie("XSRF-TOKEN");
    String value = JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    assertThat(csrf).isNotNull();
    assertThat(value).isNotBlank();
    return mockMvc.perform(
        patch(URL + "/{id}/read", id)
            .cookie(csrf)
            .header("X-XSRF-TOKEN", value)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
  }

  private LocalDateTime persistedReadAt(Long id) {
    entityManager.flush();
    entityManager.clear();
    return jdbc.queryForObject(
        "SELECT read_at FROM notifications WHERE id = ?", LocalDateTime.class, id);
  }

  private ResultActions listWithToken(String accessToken) throws Exception {
    return mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
  }

  private String issueValidToken() throws Exception {
    String accessToken = token();
    listWithToken(accessToken)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(3));
    return accessToken;
  }

  private void deactivateMembership() {
    entityManager.flush();
    assertThat(
            jdbc.update(
                """
        UPDATE tenant_memberships
        SET status = 'INACTIVE',
            ended_at = CURRENT_TIMESTAMP(6),
            updated_at = CURRENT_TIMESTAMP(6)
        WHERE tenant_id = ? AND user_id = ?
        """,
                first.tenantId(),
                first.userId()))
        .isEqualTo(1);
    entityManager.clear();
  }

  private void deactivateTenant() {
    entityManager.flush();
    assertThat(
            jdbc.update(
                """
        UPDATE tenants
        SET status = 'INACTIVE',
            updated_at = CURRENT_TIMESTAMP(6)
        WHERE id = ?
        """,
                first.tenantId()))
        .isEqualTo(1);
    entityManager.clear();
  }

  @Test
  void rejectsListAfterMembershipDeactivation() throws Exception {
    String accessToken = issueValidToken();
    deactivateMembership();

    listWithToken(accessToken)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_MEMBERSHIP_REQUIRED"));
  }

  @Test
  void rejectsReadAfterMembershipDeactivation() throws Exception {
    String accessToken = issueValidToken();
    assertThat(persistedReadAt(oldest)).isNull();

    deactivateMembership();

    var result = read(oldest, accessToken);
    assertThat(persistedReadAt(oldest)).isNull();

    result
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_MEMBERSHIP_REQUIRED"));
  }

  @Test
  void rejectsListAfterTenantDeactivation() throws Exception {
    String accessToken = issueValidToken();
    deactivateTenant();

    listWithToken(accessToken)
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }

  @Test
  void rejectsReadAfterTenantDeactivation() throws Exception {
    String accessToken = issueValidToken();
    assertThat(persistedReadAt(oldest)).isNull();

    deactivateTenant();

    var result = read(oldest, accessToken);
    assertThat(persistedReadAt(oldest)).isNull();

    result.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }
}
