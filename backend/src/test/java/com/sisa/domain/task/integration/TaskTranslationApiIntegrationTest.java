package com.sisa.domain.task.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.client.TranslationClient;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * 업무 지시 번역 API를 실제 Security Filter Chain, 회사 선택(TENANT Scope), MySQL, Redis로 검증한다 (TRN-API-04,
 * TRN-API-05).
 *
 * <p>Azure 대신 호출 횟수와 장애를 제어할 수 있는 테스트용 번역 클라이언트를 사용한다. 거부된 요청은 호출 횟수(Redis)와 번역 클라이언트 호출이 모두 0인지
 * 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({
  TestcontainersConfiguration.class,
  TaskTranslationApiIntegrationTest.TranslatorConfig.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class TaskTranslationApiIntegrationTest {

  private static final String PASSWORD = "TaskTranslationPassword123!";
  private static final String RATE_LIMIT_KEY_PREFIX = "trn:rate-limit:";
  private static final String TITLE = "店舗清掃";
  private static final String CONTENT = "開店前に店舗を清掃してください。";

  // 다른 통합 테스트의 고정 ID와 겹치지 않도록 큰 값에서 시작한다.
  private static final AtomicLong FIXTURE_SEQUENCE = new AtomicLong(90000L);

  /** 「[언어 코드] 원문」을 반환하고, 지정한 순번의 호출을 실패시킬 수 있는 테스트용 번역 클라이언트. */
  static class ControllableTranslationClient implements TranslationClient {

    private final AtomicInteger calls = new AtomicInteger();
    private volatile int failAtCall = -1;

    @Override
    public TranslationResult translate(String text, Language targetLanguage) {
      int call = calls.incrementAndGet();
      if (failAtCall > 0 && call >= failAtCall) {
        throw new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE);
      }
      return new TranslationResult("[" + targetLanguage.getCode() + "] " + text, targetLanguage);
    }

    int calls() {
      return calls.get();
    }

    /** 지금부터 n번째 호출부터 실패시킨다. */
    void failFromNextCall(int n) {
      failAtCall = calls.get() + n;
    }

    void recover() {
      failAtCall = -1;
    }
  }

  @TestConfiguration
  static class TranslatorConfig {

    @Bean
    @Primary
    ControllableTranslationClient controllableTranslationClient() {
      return new ControllableTranslationClient();
    }
  }

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PasswordEncoder passwordEncoder;

  @Autowired private TaskRepository taskRepository;

  @Autowired private TaskAssignmentRepository assignmentRepository;

  @Autowired private ControllableTranslationClient client;

  @Autowired private StringRedisTemplate redisTemplate;

  @AfterEach
  void recoverClient() {
    client.recover();
  }

  // ===== 정상 동작 =====

  @Test
  @DisplayName("본사 관리자는 업무 제목과 본문을 번역하고 sourceVersion은 업무 버전이다")
  void hqAdminTranslatesTask() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String token = loginTenant(fixture.hqEmail(), fixture.tenantId());
    int callsBefore = client.calls();

    mockMvc
        .perform(translateTask(fixture.tenantId(), fixture.taskId(), token, "ko"))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.taskId").value(fixture.taskId()))
        .andExpect(jsonPath("$.sourceVersion").value(fixture.taskVersion()))
        .andExpect(jsonPath("$.targetLanguage").value("ko"))
        .andExpect(jsonPath("$.translatedTitle").value("[ko] " + TITLE))
        .andExpect(jsonPath("$.translatedContent").value("[ko] " + CONTENT));

    assertThat(client.calls()).isEqualTo(callsBefore + 2);
    // 제목과 본문을 번역해도 호출 횟수는 1회
    assertThat(counted(fixture.hqId())).isEqualTo("1");
    assertUnchanged(fixture);
  }

  @Test
  @DisplayName("배정된 직원은 배정 업무를 번역하고 sourceVersion은 배정 상세의 taskVersion과 같다")
  void assignedStaffTranslatesAssignment() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String token = loginTenant(fixture.staffEmail(), fixture.tenantId());

    MvcResult detail =
        mockMvc
            .perform(
                get(
                        "/api/tenants/{tenantId}/assignments/{assignmentId}",
                        fixture.tenantId(),
                        fixture.assignmentId())
                    .header(HttpHeaders.AUTHORIZATION, bearer(token)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.version").value(fixture.assignmentVersion()))
            .andExpect(jsonPath("$.taskVersion").value(fixture.taskVersion()))
            .andReturn();
    Number taskVersion = JsonPath.read(detail.getResponse().getContentAsString(), "$.taskVersion");

    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.assignmentId").value(fixture.assignmentId()))
        .andExpect(jsonPath("$.taskId").value(fixture.taskId()))
        .andExpect(jsonPath("$.sourceVersion").value(taskVersion.longValue()))
        .andExpect(jsonPath("$.translatedTitle").value("[ko] " + TITLE))
        .andExpect(jsonPath("$.translatedContent").value("[ko] " + CONTENT));

    assertThat(counted(fixture.staffId())).isEqualTo("1");
    assertUnchanged(fixture);
  }

  @Test
  @DisplayName("지점 관리자와 본사 관리자도 배정 업무를 영어·일본어로 번역할 수 있다")
  void managerAndHqTranslateAssignment() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());
    String hqToken = loginTenant(fixture.hqEmail(), fixture.tenantId());

    mockMvc
        .perform(
            translateAssignment(fixture.tenantId(), fixture.assignmentId(), managerToken, "en"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.translatedTitle").value("[en] " + TITLE));
    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), hqToken, "ja"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.targetLanguage").value("ja"));

    assertThat(counted(fixture.managerId())).isEqualTo("1");
    assertThat(counted(fixture.hqId())).isEqualTo("1");
  }

  @Test
  @DisplayName("본문이 없는 업무는 제목만 번역하고 translatedContent는 null이다")
  void translatesTaskWithoutContent() throws Exception {
    Fixture fixture = createFixture(null);
    String token = loginTenant(fixture.staffEmail(), fixture.tenantId());
    int callsBefore = client.calls();

    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.translatedTitle").value("[ko] " + TITLE))
        .andExpect(jsonPath("$.translatedContent").doesNotExist());

    assertThat(client.calls()).isEqualTo(callsBefore + 1);
    assertThat(counted(fixture.staffId())).isEqualTo("1");
  }

  // ===== 인증·CSRF·Scope =====

  @Test
  @DisplayName("인증하지 않은 요청은 401이고 번역하지 않는다")
  void rejectsUnauthenticated() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    int callsBefore = client.calls();

    mockMvc
        .perform(
            withCsrf(
                post(
                        "/api/tenants/{tenantId}/assignments/{assignmentId}/translations",
                        fixture.tenantId(),
                        fixture.assignmentId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"targetLanguage\":\"ko\"}")))
        .andExpect(status().isUnauthorized());

    assertThat(client.calls()).isEqualTo(callsBefore);
  }

  @Test
  @DisplayName("회사를 선택하지 않은 ACCOUNT Scope 토큰은 거부한다")
  void rejectsAccountScope() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String accountToken = loginAccount(fixture.hqEmail()).accessToken();
    int callsBefore = client.calls();

    mockMvc
        .perform(translateTask(fixture.tenantId(), fixture.taskId(), accountToken, "ko"))
        .andExpect(status().isForbidden());

    assertNotTranslated(fixture.hqId(), callsBefore);
  }

  @Test
  @DisplayName("CSRF 토큰이 없거나 일치하지 않으면 거부한다")
  void rejectsMissingOrMismatchedCsrf() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String token = loginTenant(fixture.staffEmail(), fixture.tenantId());
    int callsBefore = client.calls();
    String url =
        "/api/tenants/%d/assignments/%d/translations"
            .formatted(fixture.tenantId(), fixture.assignmentId());

    mockMvc
        .perform(
            post(url)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isForbidden());

    // 쿠키의 CSRF 토큰과 다른 값을 헤더로 보낸다.
    Cookie csrfCookie =
        mockMvc.perform(get("/api/auth/csrf")).andReturn().getResponse().getCookie("XSRF-TOKEN");
    assertThat(csrfCookie).isNotNull();
    mockMvc
        .perform(
            post(url)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .cookie(csrfCookie)
                .header("X-XSRF-TOKEN", "mismatched-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isForbidden());

    assertNotTranslated(fixture.staffId(), callsBefore);
  }

  @Test
  @DisplayName("URL의 회사가 선택한 회사와 다르면 두 API 모두 거부한다")
  void rejectsPathTenantMismatch() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    Fixture other = createFixture(CONTENT);
    String token = loginTenant(fixture.hqEmail(), fixture.tenantId());
    int callsBefore = client.calls();

    mockMvc
        .perform(translateTask(other.tenantId(), other.taskId(), token, "ko"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));
    mockMvc
        .perform(translateAssignment(other.tenantId(), other.assignmentId(), token, "ko"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    assertNotTranslated(fixture.hqId(), callsBefore);
    assertUnchanged(other);
  }

  // ===== 권한·Tenant 격리 =====

  @Test
  @DisplayName("다른 회사의 업무·배정 ID로는 번역할 수 없다(404)")
  void rejectsResourcesOfOtherTenant() throws Exception {
    Fixture owner = createFixture(CONTENT);
    Fixture foreign = createFixture(CONTENT);
    String foreignHqToken = loginTenant(foreign.hqEmail(), foreign.tenantId());
    int callsBefore = client.calls();

    mockMvc
        .perform(translateTask(foreign.tenantId(), owner.taskId(), foreignHqToken, "ko"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));
    mockMvc
        .perform(
            translateAssignment(foreign.tenantId(), owner.assignmentId(), foreignHqToken, "ko"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));

    assertNotTranslated(foreign.hqId(), callsBefore);
    assertUnchanged(owner);
  }

  @Test
  @DisplayName("일반 직원과 지점 관리자는 본사 관리자용 업무 번역 API를 사용할 수 없다")
  void rejectsNonHqOnTaskApi() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());
    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());
    int callsBefore = client.calls();

    mockMvc
        .perform(translateTask(fixture.tenantId(), fixture.taskId(), staffToken, "ko"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));
    mockMvc
        .perform(translateTask(fixture.tenantId(), fixture.taskId(), managerToken, "ko"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    assertNotTranslated(fixture.staffId(), callsBefore);
    assertNotTranslated(fixture.managerId(), callsBefore);
  }

  @Test
  @DisplayName("같은 지점이라도 다른 직원에게 배정된 업무는 번역할 수 없다")
  void rejectsStaffOfOtherAssignee() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    Long coworkerId = fixture.base() + 5L;
    Long coworkerMembershipId = fixture.base() + 15L;
    String coworkerEmail = "task-translation-coworker-" + fixture.base() + "@example.com";
    createUser(coworkerId, coworkerEmail);
    createMembership(coworkerMembershipId, fixture.tenantId(), coworkerId, "MEMBER");
    createBranchMembership(fixture.tenantId(), fixture.branchId(), coworkerMembershipId, "STAFF");

    String token = loginTenant(coworkerEmail, fixture.tenantId());
    int callsBefore = client.calls();

    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    assertNotTranslated(coworkerId, callsBefore);
  }

  @Test
  @DisplayName("다른 지점의 관리자는 배정 업무를 번역할 수 없다")
  void rejectsManagerOfOtherBranch() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    Long otherBranchId = fixture.base() + 6L;
    createBranch(otherBranchId, fixture.tenantId());
    Long outsiderId = fixture.base() + 7L;
    Long outsiderMembershipId = fixture.base() + 17L;
    String outsiderEmail = "task-translation-outsider-" + fixture.base() + "@example.com";
    createUser(outsiderId, outsiderEmail);
    createMembership(outsiderMembershipId, fixture.tenantId(), outsiderId, "MEMBER");
    createBranchMembership(fixture.tenantId(), otherBranchId, outsiderMembershipId, "MANAGER");

    String token = loginTenant(outsiderEmail, fixture.tenantId());
    int callsBefore = client.calls();

    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    assertNotTranslated(outsiderId, callsBefore);
  }

  @Test
  @DisplayName("지점 소속이 비활성화된 직원은 상세 조회와 같이 번역도 거부된다")
  void rejectsStaffWithInactiveBranchMembership() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String token = loginTenant(fixture.staffEmail(), fixture.tenantId());
    jdbc.update(
        "UPDATE branch_memberships SET status = 'INACTIVE', unassigned_at = NOW(6)"
            + " WHERE tenant_membership_id = ?",
        fixture.staffMembershipId());
    int callsBefore = client.calls();

    int detailStatus =
        mockMvc
            .perform(
                get(
                        "/api/tenants/{tenantId}/assignments/{assignmentId}",
                        fixture.tenantId(),
                        fixture.assignmentId())
                    .header(HttpHeaders.AUTHORIZATION, bearer(token)))
            .andReturn()
            .getResponse()
            .getStatus();

    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    assertThat(detailStatus).isEqualTo(403);
    assertNotTranslated(fixture.staffId(), callsBefore);
  }

  @Test
  @DisplayName("회사 소속이 비활성화된 사용자는 상세 조회와 같이 번역도 거부된다")
  void rejectsInactiveTenantMembership() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String token = loginTenant(fixture.hqEmail(), fixture.tenantId());
    jdbc.update(
        "UPDATE tenant_memberships SET status = 'INACTIVE', ended_at = NOW(6) WHERE id = ?",
        fixture.hqMembershipId());
    int callsBefore = client.calls();

    int detailStatus =
        mockMvc
            .perform(
                get("/api/tenants/{tenantId}/tasks/{taskId}", fixture.tenantId(), fixture.taskId())
                    .header(HttpHeaders.AUTHORIZATION, bearer(token)))
            .andReturn()
            .getResponse()
            .getStatus();
    int taskStatus =
        mockMvc
            .perform(translateTask(fixture.tenantId(), fixture.taskId(), token, "ko"))
            .andReturn()
            .getResponse()
            .getStatus();
    int assignmentStatus =
        mockMvc
            .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
            .andReturn()
            .getResponse()
            .getStatus();

    assertThat(detailStatus).isIn(401, 403);
    assertThat(taskStatus).isEqualTo(detailStatus);
    assertThat(assignmentStatus).isEqualTo(detailStatus);
    assertNotTranslated(fixture.hqId(), callsBefore);
  }

  // ===== 오류 동작 =====

  @Test
  @DisplayName("지원하지 않는 언어·없는 업무·없는 배정은 호출 횟수를 세지 않는다")
  void rejectsInvalidLanguageAndMissingResources() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String token = loginTenant(fixture.hqEmail(), fixture.tenantId());
    int callsBefore = client.calls();

    mockMvc
        .perform(translateTask(fixture.tenantId(), fixture.taskId(), token, "zh"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TRN_LANGUAGE_UNSUPPORTED"));
    mockMvc
        .perform(translateTask(fixture.tenantId(), fixture.taskId() + 999_999L, token, "ko"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));
    mockMvc
        .perform(
            translateAssignment(fixture.tenantId(), fixture.assignmentId() + 999_999L, token, "ko"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));
    mockMvc
        .perform(
            withCsrf(
                post(
                        "/api/tenants/{tenantId}/tasks/{taskId}/translations",
                        fixture.tenantId(),
                        fixture.taskId())
                    .header(HttpHeaders.AUTHORIZATION, bearer(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}")))
        .andExpect(status().isBadRequest());

    assertNotTranslated(fixture.hqId(), callsBefore);
  }

  @Test
  @DisplayName("업무 번역과 배정 번역은 같은 호출 횟수(분당 5회)를 공유하고 6회째는 429이다")
  void sharesRateLimitAcrossTaskAndAssignment() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String token = loginTenant(fixture.hqEmail(), fixture.tenantId());

    for (int i = 0; i < 3; i++) {
      mockMvc
          .perform(translateTask(fixture.tenantId(), fixture.taskId(), token, "ko"))
          .andExpect(status().isOk());
    }
    for (int i = 0; i < 2; i++) {
      mockMvc
          .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "en"))
          .andExpect(status().isOk());
    }
    int callsBefore = client.calls();

    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("TRN_RATE_LIMITED"));

    assertThat(client.calls()).isEqualTo(callsBefore);
    // 기존 Lua 스크립트는 INCR 후 상한과 비교하므로, 거부된 6회째도 카운터는 6이 된다.
    assertThat(counted(fixture.hqId())).isEqualTo("6");
  }

  @Test
  @DisplayName("번역 공급자 장애(제목 또는 본문)는 503이고 일부 결과를 반환하지 않으며 업무를 변경하지 않는다")
  void providerFailureReturnsServiceUnavailable() throws Exception {
    Fixture fixture = createFixture(CONTENT);
    String token = loginTenant(fixture.staffEmail(), fixture.tenantId());

    // 제목 번역 실패
    client.failFromNextCall(1);
    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("TRN_PROVIDER_UNAVAILABLE"))
        .andExpect(jsonPath("$.translatedTitle").doesNotExist());

    // 제목은 성공, 본문 번역 실패
    client.failFromNextCall(2);
    mockMvc
        .perform(translateAssignment(fixture.tenantId(), fixture.assignmentId(), token, "ko"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("TRN_PROVIDER_UNAVAILABLE"))
        .andExpect(jsonPath("$.translatedTitle").doesNotExist());

    // 실패한 요청도 횟수는 요청마다 1회
    assertThat(counted(fixture.staffId())).isEqualTo("2");
    assertUnchanged(fixture);
  }

  // ===== 준비용 도구 =====

  private Fixture createFixture(String content) {
    long base = FIXTURE_SEQUENCE.addAndGet(100L);

    Long tenantId = base;
    Long branchId = base + 1L;
    Long hqId = base + 2L;
    Long staffId = base + 3L;
    Long managerId = base + 4L;
    Long hqMembershipId = base + 11L;
    Long staffMembershipId = base + 12L;
    Long managerMembershipId = base + 13L;

    String hqEmail = "task-translation-hq-" + base + "@example.com";
    String staffEmail = "task-translation-staff-" + base + "@example.com";
    String managerEmail = "task-translation-manager-" + base + "@example.com";

    createUser(hqId, hqEmail);
    createUser(staffId, staffEmail);
    createUser(managerId, managerEmail);

    jdbc.update(
        """
      INSERT INTO tenants (id, name, status, created_at, updated_at)
      VALUES (?, ?, 'ACTIVE', NOW(6), NOW(6))
      """,
        tenantId,
        "Task Translation Tenant " + base);

    createMembership(hqMembershipId, tenantId, hqId, "HQ_ADMIN");
    createMembership(staffMembershipId, tenantId, staffId, "MEMBER");
    createMembership(managerMembershipId, tenantId, managerId, "MEMBER");
    createBranch(branchId, tenantId);
    createBranchMembership(tenantId, branchId, staffMembershipId, "STAFF");
    createBranchMembership(tenantId, branchId, managerMembershipId, "MANAGER");

    LocalDateTime now = LocalDateTime.now();
    Task task = Task.create(tenantId, hqId, TITLE, content, now.plusDays(7));
    task.publish(now);
    Task savedTask = taskRepository.saveAndFlush(task);

    TaskAssignment assignment =
        assignmentRepository.saveAndFlush(
            TaskAssignment.create(
                tenantId, savedTask.getId(), branchId, staffMembershipId, hqId, now));

    // 배정 버전과 업무 버전이 다르도록 배정 버전을 올려 둔다. (번역은 업무 버전을 반환해야 한다)
    jdbc.update("UPDATE task_assignments SET version = 7 WHERE id = ?", assignment.getId());

    Long taskVersion = versionOf("tasks", savedTask.getId());
    assertThat(taskVersion).isNotEqualTo(7L);

    return new Fixture(
        base,
        tenantId,
        branchId,
        savedTask.getId(),
        taskVersion,
        assignment.getId(),
        7L,
        hqId,
        staffId,
        managerId,
        hqMembershipId,
        staffMembershipId,
        hqEmail,
        staffEmail,
        managerEmail);
  }

  private Long versionOf(String table, Long id) {
    return jdbc.queryForObject("SELECT version FROM " + table + " WHERE id = ?", Long.class, id);
  }

  private void createUser(Long id, String email) {
    jdbc.update(
        """
      INSERT INTO users
        (id, email, display_name, status, email_verified_at, created_at, updated_at)
      VALUES (?, ?, 'Task Translation User', 'ACTIVE', NOW(6), NOW(6), NOW(6))
      """,
        id,
        email);
    jdbc.update(
        """
      INSERT INTO local_credentials (user_id, password_hash, created_at, updated_at)
      VALUES (?, ?, NOW(6), NOW(6))
      """,
        id,
        passwordEncoder.encode(PASSWORD));
  }

  private void createMembership(Long id, Long tenantId, Long userId, String role) {
    jdbc.update(
        """
      INSERT INTO tenant_memberships
        (id, tenant_id, user_id, role, status, joined_at, ended_at, created_at, updated_at)
      VALUES (?, ?, ?, ?, 'ACTIVE', NOW(6), NULL, NOW(6), NOW(6))
      """,
        id,
        tenantId,
        userId,
        role);
  }

  private void createBranch(Long id, Long tenantId) {
    jdbc.update(
        """
      INSERT INTO branches (id, tenant_id, name, address, status, created_at, updated_at)
      VALUES (?, ?, ?, 'Test address', 'ACTIVE', NOW(6), NOW(6))
      """,
        id,
        tenantId,
        "Task Translation Branch " + id);
  }

  private void createBranchMembership(
      Long tenantId, Long branchId, Long membershipId, String role) {
    jdbc.update(
        """
      INSERT INTO branch_memberships
        (tenant_id, branch_id, tenant_membership_id, role, status,
         assigned_at, unassigned_at, created_at, updated_at)
      VALUES (?, ?, ?, ?, 'ACTIVE', NOW(6), NULL, NOW(6), NOW(6))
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
                            "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.scope").value("ACCOUNT"))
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
                        .content("{\"tenantId\":\"%s\"}".formatted(tenantId))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.scope").value("TENANT"))
            .andReturn();

    return JsonPath.read(selected.getResponse().getContentAsString(), "$.accessToken");
  }

  private RequestBuilder translateTask(Long tenantId, Long taskId, String token, String language)
      throws Exception {
    return translate(
        "/api/tenants/%d/tasks/%d/translations".formatted(tenantId, taskId), token, language);
  }

  private RequestBuilder translateAssignment(
      Long tenantId, Long assignmentId, String token, String language) throws Exception {
    return translate(
        "/api/tenants/%d/assignments/%d/translations".formatted(tenantId, assignmentId),
        token,
        language);
  }

  private RequestBuilder translate(String url, String token, String language) throws Exception {
    return withCsrf(
        post(url)
            .header(HttpHeaders.AUTHORIZATION, bearer(token))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetLanguage\":\"%s\"}".formatted(language)));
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

  private static String bearer(String token) {
    return "Bearer " + token;
  }

  /** 사용자의 번역 호출 횟수(Redis)를 반환한다. 센 적이 없으면 null. */
  private String counted(Long userId) {
    return redisTemplate.opsForValue().get(RATE_LIMIT_KEY_PREFIX + userId);
  }

  private void assertNotTranslated(Long userId, int callsBefore) {
    assertThat(counted(userId)).isNull();
    assertThat(client.calls()).isEqualTo(callsBefore);
  }

  /** 번역 API는 업무·배정을 읽기만 한다. 원문, 상태, 버전이 그대로인지 확인한다. */
  private void assertUnchanged(Fixture fixture) {
    assertThat(versionOf("tasks", fixture.taskId())).isEqualTo(fixture.taskVersion());
    assertThat(versionOf("task_assignments", fixture.assignmentId()))
        .isEqualTo(fixture.assignmentVersion());
    assertThat(
            jdbc.queryForObject(
                "SELECT title FROM tasks WHERE id = ?", String.class, fixture.taskId()))
        .isEqualTo(TITLE);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM tasks WHERE id = ?", String.class, fixture.taskId()))
        .isEqualTo("PUBLISHED");
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM task_assignments WHERE id = ?",
                String.class,
                fixture.assignmentId()))
        .isEqualTo("ASSIGNED");
  }

  private record Fixture(
      long base,
      Long tenantId,
      Long branchId,
      Long taskId,
      Long taskVersion,
      Long assignmentId,
      Long assignmentVersion,
      Long hqId,
      Long staffId,
      Long managerId,
      Long hqMembershipId,
      Long staffMembershipId,
      String hqEmail,
      String staffEmail,
      String managerEmail) {}

  private record AccountLogin(String accessToken, String refreshToken) {}
}
