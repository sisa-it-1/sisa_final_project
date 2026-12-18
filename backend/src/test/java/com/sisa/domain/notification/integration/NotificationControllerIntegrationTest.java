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
class NotificationControllerIntegrationTest {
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

  private ResultActions read(Long id) throws Exception {
    var result = mockMvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
    Cookie csrf = result.getResponse().getCookie("XSRF-TOKEN");
    String value = JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    assertThat(csrf).isNotNull();
    assertThat(value).isNotBlank();
    return mockMvc.perform(
        patch(URL + "/{id}/read", id)
            .cookie(csrf)
            .header("X-XSRF-TOKEN", value)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token()));
  }

  private LocalDateTime persistedReadAt(Long id) {
    entityManager.flush();
    entityManager.clear();
    return jdbc.queryForObject(
        "SELECT read_at FROM notifications WHERE id = ?", LocalDateTime.class, id);
  }

  @Test
  void listsOwnNotifications() throws Exception {
    mockMvc
        .perform(list())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(3))
        .andExpect(jsonPath("$.items[0].id").value(newest.intValue()))
        .andExpect(jsonPath("$.items[1].id").value(middle.intValue()))
        .andExpect(jsonPath("$.items[2].id").value(oldest.intValue()))
        .andExpect(jsonPath("$.items[0].assignmentId").value(first.assignmentId().intValue()))
        .andExpect(jsonPath("$.items[0].eventType").value("TASK_ASSIGNED"))
        .andExpect(jsonPath("$.items[0].message").value("通知テスト"));
  }

  @Test
  void defaultPagination() throws Exception {
    mockMvc
        .perform(list())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20))
        .andExpect(jsonPath("$.totalElements").value(3))
        .andExpect(jsonPath("$.totalPages").value(1));
  }

  @Test
  void unreadFilter() throws Exception {
    mockMvc
        .perform(list().param("unreadOnly", "true"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.items[0].id").value(newest.intValue()))
        .andExpect(jsonPath("$.items[1].id").value(oldest.intValue()));
  }

  @Test
  void paginationAndOrder() throws Exception {
    mockMvc
        .perform(list().param("page", "1").param("size", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(middle.intValue()))
        .andExpect(jsonPath("$.totalPages").value(3));
  }

  @Test
  void emptyPage() throws Exception {
    mockMvc
        .perform(list().param("page", "10"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.totalElements").value(3));
  }

  @Test
  void invalidPage() throws Exception {
    for (String[] pair : new String[][] {{"page", "-1"}, {"size", "0"}, {"size", "101"}}) {
      mockMvc
          .perform(list().param(pair[0], pair[1]))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("NTF_INVALID_PAGE"));
    }
  }

  @Test
  void malformedParameter() throws Exception {
    mockMvc
        .perform(list().param("page", "abc"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_INVALID_REQUEST"));
  }

  @Test
  void hidesInternalFields() throws Exception {
    mockMvc
        .perform(list())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[*].tenantId").isEmpty())
        .andExpect(jsonPath("$.items[*].recipientUserId").isEmpty())
        .andExpect(jsonPath("$.items[*].eventKey").isEmpty());
  }

  @Test
  void listNoStore() throws Exception {
    mockMvc
        .perform(list())
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
  }

  @Test
  void marksOwnNotification() throws Exception {
    assertThat(persistedReadAt(oldest)).isNull();
    var result =
        read(oldest)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(oldest.intValue()))
            .andExpect(jsonPath("$.readAt").isNotEmpty())
            .andReturn();
    String time = JsonPath.read(result.getResponse().getContentAsString(), "$.readAt");
    assertThat(persistedReadAt(oldest)).isEqualTo(LocalDateTime.parse(time));
    assertThat(persistedReadAt(newest)).isNull();
  }

  @Test
  void repeatedRead() throws Exception {
    String initial =
        JsonPath.read(
            read(oldest).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
            "$.readAt");
    read(oldest).andExpect(status().isOk()).andExpect(jsonPath("$.readAt").value(initial));
    assertThat(persistedReadAt(oldest)).isEqualTo(LocalDateTime.parse(initial));
  }

  @Test
  void missingNotification() throws Exception {
    read(Long.MAX_VALUE)
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NTF_NOT_FOUND"));
  }

  @Test
  void otherTenantNotification() throws Exception {
    read(otherTenant)
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NTF_NOT_FOUND"));
    assertThat(persistedReadAt(otherTenant)).isNull();
  }

  @Test
  void otherRecipientNotification() throws Exception {
    read(otherRecipient)
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NTF_NOT_FOUND"));
    assertThat(persistedReadAt(otherRecipient)).isNull();
  }

  @Test
  void invalidNotificationId() throws Exception {
    read(0L).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NTF_NOT_FOUND"));
  }

  @Test
  void readNoStore() throws Exception {
    read(oldest)
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
  }
}
