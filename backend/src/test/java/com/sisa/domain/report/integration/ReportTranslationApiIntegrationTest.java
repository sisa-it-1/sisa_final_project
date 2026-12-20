package com.sisa.domain.report.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.domain.translation.client.FakeTranslationClient;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * 업무 보고서 번역 API를 실제 Security Filter Chain, 회사 선택(TENANT Scope), DB 및 Redis로 검증한다 (TRN-API-03).
 *
 * <p>Azure 대신 FakeTranslationClient를 사용한다. 권한 오류일 때는 호출 횟수(Redis)와 번역 클라이언트 호출이 모두 0인지 확인한다.
 */
@SpringBootTest(
    properties = {
      "app.report.submit.enabled=true",
      "app.report.review.enabled=true",
      "app.report.query.enabled=true",
      "app.report.attachment.enabled=true",
      "app.report.cleanup.enabled=false"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({
  TestcontainersConfiguration.class,
  ReportTranslationApiIntegrationTest.FakeTranslatorConfig.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class ReportTranslationApiIntegrationTest {

  private static final String PASSWORD = "ReportTranslationPassword123!";

  private static final String RATE_LIMIT_KEY_PREFIX = "trn:rate-limit:";

  private static final String MEMO = "作業が完了しました";

  private static final String REJECTION_REASON = "写真を追加してください";

  private static final Path STORAGE_ROOT = createStorageRoot();

  // 다른 통합 테스트의 고정 ID와 겹치지 않도록 큰 값에서 시작한다.
  private static final AtomicLong FIXTURE_SEQUENCE = new AtomicLong(80000L);

  /** 실제 Azure 클라이언트 대신 호출 횟수를 셀 수 있는 가짜 번역 클라이언트를 사용한다. */
  @TestConfiguration
  static class FakeTranslatorConfig {

    @Bean
    @Primary
    FakeTranslationClient fakeTranslationClient() {
      return new FakeTranslationClient();
    }
  }

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PasswordEncoder passwordEncoder;

  @Autowired private TaskRepository taskRepository;

  @Autowired private TaskAssignmentRepository assignmentRepository;

  @Autowired private FakeTranslationClient fakeClient;

  @Autowired private StringRedisTemplate redisTemplate;

  @DynamicPropertySource
  static void configureStorage(DynamicPropertyRegistry registry) {

    registry.add("app.report.storage.root", STORAGE_ROOT::toString);
  }

  private static Path createStorageRoot() {

    try {
      return Files.createTempDirectory("report-translation-test-");
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @AfterAll
  static void removeStorageRoot() throws IOException {

    Files.deleteIfExists(STORAGE_ROOT);
  }

  @Test
  void staffTranslatesOwnRejectedReport() throws Exception {

    Fixture fixture = createFixture();
    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());
    int callsBefore = fakeClient.getCallCount();

    mockMvc
        .perform(translateRequest(fixture.reportId(), staffToken, "ko"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value(fixture.reportId().toString()))
        .andExpect(jsonPath("$.sourceVersion").value(1))
        .andExpect(jsonPath("$.targetLanguage").value("ko"))
        .andExpect(jsonPath("$.translatedMemo").value("[ko] " + MEMO))
        .andExpect(jsonPath("$.translatedRejectionReason").value("[ko] " + REJECTION_REASON));

    // 메모와 반려 사유를 번역하고, 호출 횟수는 1회로 센다.
    assertThat(fakeClient.getCallCount() - callsBefore).isEqualTo(2);
    assertThat(countedTranslations(fixture.staffId())).isEqualTo("1");

    // 번역해도 보고서는 바뀌지 않는다.
    assertReportUnchanged(fixture);
  }

  @Test
  void managerWithReviewPermissionTranslatesReport() throws Exception {

    Fixture fixture = createFixture();
    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    mockMvc
        .perform(translateRequest(fixture.reportId(), managerToken, "en"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.translatedMemo").value("[en] " + MEMO))
        .andExpect(jsonPath("$.translatedRejectionReason").value("[en] " + REJECTION_REASON));

    assertThat(countedTranslations(fixture.managerId())).isEqualTo("1");
  }

  @Test
  void rejectsUnauthenticatedRequestWithValidCsrf() throws Exception {

    Fixture fixture = createFixture();
    int callsBefore = fakeClient.getCallCount();

    mockMvc
        .perform(
            withCsrf(
                post("/api/reports/{reportId}/translations", fixture.reportId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"targetLanguage\":\"ko\"}")))
        .andExpect(status().isUnauthorized());

    assertThat(fakeClient.getCallCount()).isEqualTo(callsBefore);
  }

  @Test
  void rejectsAccountScopeToken() throws Exception {

    Fixture fixture = createFixture();
    String accountToken = loginAccount(fixture.staffEmail()).accessToken();
    int callsBefore = fakeClient.getCallCount();

    mockMvc
        .perform(translateRequest(fixture.reportId(), accountToken, "ko"))
        .andExpect(status().isForbidden());

    assertNotTranslated(fixture.staffId(), callsBefore);
  }

  @Test
  void rejectsRequestWithoutCsrfToken() throws Exception {

    Fixture fixture = createFixture();
    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());
    int callsBefore = fakeClient.getCallCount();

    mockMvc
        .perform(
            post("/api/reports/{reportId}/translations", fixture.reportId())
                .header(HttpHeaders.AUTHORIZATION, bearer(staffToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isForbidden());

    assertNotTranslated(fixture.staffId(), callsBefore);
  }

  @Test
  void rejectsSameTenantUserWithoutReadPermission() throws Exception {

    Fixture fixture = createFixture();

    // 같은 회사의 다른 지점 관리자는 이 보고서를 조회할 수 없다.
    Long otherBranchId = createBranch(fixture.tenantId(), "Other branch " + fixture.tenantId());
    Long outsiderId = fixture.tenantId() + 50L;
    String outsiderEmail = "report-translation-outsider-" + fixture.tenantId() + "@example.com";
    createUser(outsiderId, outsiderEmail);
    Long outsiderMembershipId = fixture.tenantId() + 60L;
    createMembership(outsiderMembershipId, fixture.tenantId(), outsiderId, "MEMBER");
    createBranchMembership(fixture.tenantId(), otherBranchId, outsiderMembershipId, "MANAGER");

    String outsiderToken = loginTenant(outsiderEmail, fixture.tenantId());
    int callsBefore = fakeClient.getCallCount();

    mockMvc
        .perform(translateRequest(fixture.reportId(), outsiderToken, "ko"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    assertNotTranslated(outsiderId, callsBefore);
  }

  @Test
  void returnsNotFoundForReportOfOtherTenant() throws Exception {

    Fixture owner = createFixture();
    Fixture foreign = createFixture();
    String foreignHqToken = loginTenant(foreign.hqEmail(), foreign.tenantId());
    int callsBefore = fakeClient.getCallCount();

    mockMvc
        .perform(translateRequest(owner.reportId(), foreignHqToken, "ko"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RPT_NOT_FOUND"));

    assertNotTranslated(foreign.hqId(), callsBefore);
    assertReportUnchanged(owner);
  }

  // ===== 준비용 도구 =====

  private Fixture createFixture() {

    long base = FIXTURE_SEQUENCE.addAndGet(100L);

    Long tenantId = base;
    Long branchId = base + 1L;
    Long hqId = base + 2L;
    Long staffId = base + 3L;
    Long managerId = base + 4L;

    Long hqMembershipId = base + 11L;
    Long staffMembershipId = base + 12L;
    Long managerMembershipId = base + 13L;

    String hqEmail = "report-translation-hq-" + base + "@example.com";
    String staffEmail = "report-translation-staff-" + base + "@example.com";
    String managerEmail = "report-translation-manager-" + base + "@example.com";

    createUser(hqId, hqEmail);
    createUser(staffId, staffEmail);
    createUser(managerId, managerEmail);

    jdbc.update(
        """
      INSERT INTO tenants
        (id, name, status, created_at, updated_at)
      VALUES (?, ?, 'ACTIVE', NOW(6), NOW(6))
      """,
        tenantId,
        "Report Translation Tenant " + base);

    createMembership(hqMembershipId, tenantId, hqId, "HQ_ADMIN");
    createMembership(staffMembershipId, tenantId, staffId, "MEMBER");
    createMembership(managerMembershipId, tenantId, managerId, "MEMBER");

    jdbc.update(
        """
      INSERT INTO branches
        (id, tenant_id, name, address, status, created_at, updated_at)
      VALUES (?, ?, ?, 'Test address', 'ACTIVE', NOW(6), NOW(6))
      """,
        branchId,
        tenantId,
        "Report Translation Branch " + base);

    createBranchMembership(tenantId, branchId, staffMembershipId, "STAFF");
    createBranchMembership(tenantId, branchId, managerMembershipId, "MANAGER");

    LocalDateTime now = LocalDateTime.now();

    Task task =
        Task.create(tenantId, hqId, "Report translation task", "Translate report", now.plusDays(7));
    task.publish(now);
    Task savedTask = taskRepository.saveAndFlush(task);

    TaskAssignment assignment =
        assignmentRepository.saveAndFlush(
            TaskAssignment.create(
                tenantId, savedTask.getId(), branchId, staffMembershipId, hqId, now));

    // 반려된 보고서를 직접 만든다. (번역 API는 보고서를 읽기만 한다)
    jdbc.update(
        """
      INSERT INTO reports
        (tenant_id, assignment_id, revision_no, submitted_by, memo, status,
         submitted_at, reviewed_by, reviewed_at, rejection_reason,
         created_at, updated_at, version)
      VALUES (?, ?, 1, ?, ?, 'REJECTED',
              NOW(6), ?, NOW(6), ?,
              NOW(6), NOW(6), 1)
      """,
        tenantId,
        assignment.getId(),
        staffId,
        MEMO,
        managerId,
        REJECTION_REASON);

    Long reportId =
        jdbc.queryForObject(
            "SELECT id FROM reports WHERE tenant_id = ? AND assignment_id = ?",
            Long.class,
            tenantId,
            assignment.getId());

    return new Fixture(
        tenantId, reportId, hqId, staffId, managerId, hqEmail, staffEmail, managerEmail);
  }

  private void createUser(Long id, String email) {

    jdbc.update(
        """
      INSERT INTO users
        (id, email, display_name, status,
         email_verified_at, created_at, updated_at)
      VALUES (?, ?, 'Report Translation User', 'ACTIVE',
              NOW(6), NOW(6), NOW(6))
      """,
        id,
        email);

    jdbc.update(
        """
      INSERT INTO local_credentials
        (user_id, password_hash, created_at, updated_at)
      VALUES (?, ?, NOW(6), NOW(6))
      """,
        id,
        passwordEncoder.encode(PASSWORD));
  }

  private void createMembership(Long id, Long tenantId, Long userId, String role) {

    jdbc.update(
        """
      INSERT INTO tenant_memberships
        (id, tenant_id, user_id, role, status,
         joined_at, ended_at, created_at, updated_at)
      VALUES (?, ?, ?, ?, 'ACTIVE',
              NOW(6), NULL, NOW(6), NOW(6))
      """,
        id,
        tenantId,
        userId,
        role);
  }

  private Long createBranch(Long tenantId, String name) {

    jdbc.update(
        """
      INSERT INTO branches
        (tenant_id, name, address, status, created_at, updated_at)
      VALUES (?, ?, 'Test address', 'ACTIVE', NOW(6), NOW(6))
      """,
        tenantId,
        name);

    return jdbc.queryForObject(
        "SELECT id FROM branches WHERE tenant_id = ? AND name = ?", Long.class, tenantId, name);
  }

  private void createBranchMembership(
      Long tenantId, Long branchId, Long membershipId, String role) {

    jdbc.update(
        """
      INSERT INTO branch_memberships
        (tenant_id, branch_id, tenant_membership_id,
         role, status, assigned_at, unassigned_at,
         created_at, updated_at)
      VALUES (?, ?, ?, ?, 'ACTIVE',
              NOW(6), NULL, NOW(6), NOW(6))
      """,
        tenantId,
        branchId,
        membershipId,
        role);
  }

  /** 로그인만 한 상태(ACCOUNT Scope)의 토큰과 갱신 토큰을 반환한다. */
  private AccountLogin loginAccount(String email) throws Exception {

    MvcResult login =
        mockMvc
            .perform(
                withCsrf(
                    post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            """
                {"email":"%s","password":"%s"}
                """
                                .formatted(email, PASSWORD))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.scope").value("ACCOUNT"))
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andReturn();

    String accessToken = JsonPath.read(login.getResponse().getContentAsString(), "$.accessToken");

    String refreshCookie =
        login.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
            .filter(value -> value.startsWith("refresh_token="))
            .findFirst()
            .orElseThrow();

    String refreshToken = refreshCookie.split(";", 2)[0].substring("refresh_token=".length());

    return new AccountLogin(accessToken, refreshToken);
  }

  /** 회사를 선택한 상태(TENANT Scope)의 토큰을 반환한다. */
  private String loginTenant(String email, Long tenantId) throws Exception {

    AccountLogin account = loginAccount(email);

    MvcResult selected =
        mockMvc
            .perform(
                withCsrf(
                    post("/api/auth/tenant-context")
                        .header(HttpHeaders.AUTHORIZATION, bearer(account.accessToken()))
                        .cookie(new Cookie("refresh_token", account.refreshToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            """
                {"tenantId":"%s"}
                """
                                .formatted(tenantId))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.scope").value("TENANT"))
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andReturn();

    return JsonPath.read(selected.getResponse().getContentAsString(), "$.accessToken");
  }

  private RequestBuilder translateRequest(Long reportId, String token, String targetLanguage)
      throws Exception {

    return withCsrf(
        post("/api/reports/{reportId}/translations", reportId)
            .header(HttpHeaders.AUTHORIZATION, bearer(token))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetLanguage\":\"%s\"}".formatted(targetLanguage)));
  }

  private <T extends AbstractMockHttpServletRequestBuilder<T>> T withCsrf(T request)
      throws Exception {

    MvcResult result =
        mockMvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();

    Cookie cookie = result.getResponse().getCookie("XSRF-TOKEN");

    assertThat(cookie).isNotNull();

    String token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");

    return request.cookie(cookie).header("X-XSRF-TOKEN", token);
  }

  private String bearer(String token) {

    return "Bearer " + token;
  }

  /** 사용자의 번역 호출 횟수(Redis)를 반환한다. 센 적이 없으면 null. */
  private String countedTranslations(Long userId) {

    return redisTemplate.opsForValue().get(RATE_LIMIT_KEY_PREFIX + userId);
  }

  /** 호출 횟수를 세지 않았고, 번역 클라이언트도 호출하지 않았는지 확인한다. */
  private void assertNotTranslated(Long userId, int callsBefore) {

    assertThat(countedTranslations(userId)).isNull();
    assertThat(fakeClient.getCallCount()).isEqualTo(callsBefore);
  }

  private void assertReportUnchanged(Fixture fixture) {

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM reports WHERE id = ?", String.class, fixture.reportId()))
        .isEqualTo("REJECTED");

    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM reports WHERE id = ?", Long.class, fixture.reportId()))
        .isEqualTo(1L);

    assertThat(
            jdbc.queryForObject(
                "SELECT memo FROM reports WHERE id = ?", String.class, fixture.reportId()))
        .isEqualTo(MEMO);
  }

  private record Fixture(
      Long tenantId,
      Long reportId,
      Long hqId,
      Long staffId,
      Long managerId,
      String hqEmail,
      String staffEmail,
      String managerEmail) {}

  private record AccountLogin(String accessToken, String refreshToken) {}
}
