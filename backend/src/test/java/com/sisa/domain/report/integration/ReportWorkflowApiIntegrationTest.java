package com.sisa.domain.report.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/** 실제 인증, 회사 선택, 업무 배정 및 보고 API의 통합 흐름을 검증한다. */
@SpringBootTest(
    properties = {
      "app.report.submit.enabled=true",
      "app.report.review.enabled=true",
      "app.report.query.enabled=true",
      "app.report.attachment.enabled=true",
      "app.report.cleanup.enabled=true",
      "app.report.cleanup.initial-delay=PT24H"
    })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class ReportWorkflowApiIntegrationTest {

  private static final String PASSWORD = "ReportTestPassword123!";

  private static final Path STORAGE_ROOT = createStorageRoot();

  private static final AtomicLong FIXTURE_SEQUENCE = new AtomicLong(10000L);

  @Autowired private MockMvc mockMvc;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PasswordEncoder passwordEncoder;

  @Autowired private TaskRepository taskRepository;

  @Autowired private TaskAssignmentRepository assignmentRepository;

  @DynamicPropertySource
  static void configureStorage(DynamicPropertyRegistry registry) {

    registry.add("app.report.storage.root", STORAGE_ROOT::toString);
  }

  private static Path createStorageRoot() {

    try {
      return Files.createTempDirectory("report-workflow-test-");
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** 테스트 전용 저장소만 제거한다. MySQL 및 Redis는 테스트 컨테이너 종료 시 정리된다. */
  @AfterAll
  static void removeStorageRoot() throws IOException {

    try (var entries = Files.list(STORAGE_ROOT)) {

      for (Path path : entries.toList()) {

        Files.deleteIfExists(path);
      }
    }

    Files.deleteIfExists(STORAGE_ROOT);
  }

  @Test
  void completesSubmissionRejectionResubmissionAndApproval() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    String hqToken = loginTenant(fixture.hqEmail(), fixture.tenantId());

    assertAssignment(fixture.assignmentId(), "ASSIGNED", 0L);

    // 최초 사진을 업로드한다.
    Uploaded firstAttachment = upload(fixture.assignmentId(), staffToken);

    assertAttachment(firstAttachment.id(), "STAGED", null);

    assertThat(STORAGE_ROOT.resolve(firstAttachment.storageKey())).exists();

    // 업로드한 본인은 임시 첨부파일을 조회할 수 있다.
    assertContent(firstAttachment, staffToken);

    // 최초 보고서를 제출한다.
    String firstReport = submit(fixture.assignmentId(), firstAttachment.id(), 0L, 1, staffToken);

    assertAssignment(fixture.assignmentId(), "IN_REVIEW", 1L);

    assertReport(firstReport, "SUBMITTED", 0L, 1);

    assertAttachment(firstAttachment.id(), "ATTACHED", Long.valueOf(firstReport));

    // 지점 관리자가 승인 대기 목록과 상세 내용을 확인한다.
    mockMvc
        .perform(
            get("/api/reports/review-queue")
                .param("branchId", fixture.branchId().toString())
                .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].id").value(firstReport));

    mockMvc
        .perform(
            get("/api/reports/{reportId}", firstReport)
                .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUBMITTED"))
        .andExpect(jsonPath("$.attachments[0].id").value(firstAttachment.id()))
        .andExpect(
            jsonPath("$.attachments[0].contentUrl")
                .value("/api/attachments/" + firstAttachment.id() + "/content"));

    assertContent(firstAttachment, managerToken);

    // 지점 관리자가 최초 보고서를 반려한다.
    mockMvc
        .perform(
            withCsrf(
                post("/api/reports/{reportId}/reject", firstReport)
                    .header(HttpHeaders.AUTHORIZATION, bearer(managerToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"reason\":\"Please upload a new photo\"," + "\"version\":0}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(firstReport))
        .andExpect(jsonPath("$.status").value("REJECTED"))
        .andExpect(jsonPath("$.assignmentStatus").value("REJECTED"))
        .andExpect(jsonPath("$.reviewedBy").value(fixture.managerId().toString()))
        .andExpect(jsonPath("$.rejectionReason").value("Please upload a new photo"))
        .andExpect(jsonPath("$.version").value(1));

    assertAssignment(fixture.assignmentId(), "REJECTED", 2L);

    assertReport(firstReport, "REJECTED", 1L, 1);

    // 직원이 새 사진을 업로드하고 2회차 보고서를 제출한다.
    Uploaded secondAttachment = upload(fixture.assignmentId(), staffToken);

    String secondReport = submit(fixture.assignmentId(), secondAttachment.id(), 2L, 2, staffToken);

    assertThat(secondReport).isNotEqualTo(firstReport);

    assertAssignment(fixture.assignmentId(), "IN_REVIEW", 3L);

    assertReport(secondReport, "SUBMITTED", 0L, 2);

    assertAttachment(secondAttachment.id(), "ATTACHED", Long.valueOf(secondReport));

    // 본사 관리자가 최신 회차를 승인한다.
    mockMvc
        .perform(
            withCsrf(
                post("/api/reports/{reportId}/approve", secondReport)
                    .header(HttpHeaders.AUTHORIZATION, bearer(hqToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"version\":0}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(secondReport))
        .andExpect(jsonPath("$.status").value("APPROVED"))
        .andExpect(jsonPath("$.assignmentStatus").value("APPROVED"))
        .andExpect(jsonPath("$.reviewedBy").value(fixture.hqId().toString()))
        .andExpect(jsonPath("$.version").value(1));

    assertAssignment(fixture.assignmentId(), "APPROVED", 4L);

    assertReport(secondReport, "APPROVED", 1L, 2);

    // 최초 반려 회차는 변경되거나 삭제되지 않아야 한다.
    assertReport(firstReport, "REJECTED", 1L, 1);

    assertAttachment(firstAttachment.id(), "ATTACHED", Long.valueOf(firstReport));

    assertAttachment(secondAttachment.id(), "ATTACHED", Long.valueOf(secondReport));

    // 직원에게 최신 회차순으로 전체 본인 보고 이력이 표시된다.
    mockMvc
        .perform(
            get("/api/assignments/{assignmentId}/reports", fixture.assignmentId())
                .header(HttpHeaders.AUTHORIZATION, bearer(staffToken)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.items[0].id").value(secondReport))
        .andExpect(jsonPath("$.items[0].status").value("APPROVED"))
        .andExpect(jsonPath("$.items[1].id").value(firstReport))
        .andExpect(jsonPath("$.items[1].status").value("REJECTED"));

    // 최종 승인 이후 승인 대기 목록에서 제거된다.
    mockMvc
        .perform(
            get("/api/reports/review-queue")
                .param("branchId", fixture.branchId().toString())
                .header(HttpHeaders.AUTHORIZATION, bearer(hqToken)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(0));

    // 과거 및 최신 사진이 모두 보존되어야 한다.
    assertContent(firstAttachment, staffToken);
    assertContent(secondAttachment, staffToken);

    assertThat(
            jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM reports
                WHERE tenant_id = ? AND assignment_id = ?
                """,
                Long.class,
                fixture.tenantId(),
                fixture.assignmentId()))
        .isEqualTo(2L);
  }

  @Test
  void deletesStagedAttachmentMetadataAndStoredFile() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    Uploaded attachment = upload(fixture.assignmentId(), staffToken);

    assertAttachment(attachment.id(), "STAGED", null);

    assertThat(STORAGE_ROOT.resolve(attachment.storageKey())).exists();

    mockMvc
        .perform(
            withCsrf(
                delete("/api/attachments/{attachmentId}", attachment.id())
                    .header(HttpHeaders.AUTHORIZATION, bearer(staffToken))))
        .andExpect(status().isNoContent());

    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM report_attachments WHERE id = ?",
                Long.class,
                Long.valueOf(attachment.id())))
        .isZero();

    assertThat(STORAGE_ROOT.resolve(attachment.storageKey())).doesNotExist();

    // 사진 삭제는 업무 배정이나 보고서 상태를 변경하지 않는다.
    assertAssignment(fixture.assignmentId(), "ASSIGNED", 0L);

    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM reports WHERE assignment_id = ?",
                Long.class,
                fixture.assignmentId()))
        .isZero();

    mockMvc
        .perform(
            get("/api/attachments/{attachmentId}/content", attachment.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(staffToken)))
        .andExpect(status().isNotFound());
  }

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

    String hqEmail = "report-hq-" + base + "@example.com";
    String staffEmail = "report-staff-" + base + "@example.com";
    String managerEmail = "report-manager-" + base + "@example.com";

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
        "Report Test Tenant " + base);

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
        "Report Test Branch " + base);

    createBranchMembership(tenantId, branchId, staffMembershipId, "STAFF");

    createBranchMembership(tenantId, branchId, managerMembershipId, "MANAGER");

    LocalDateTime now = LocalDateTime.now();

    Task task =
        Task.create(
            tenantId, hqId, "Report integration task", "Complete report workflow", now.plusDays(7));

    task.publish(now);

    Task savedTask = taskRepository.saveAndFlush(task);

    TaskAssignment assignment =
        assignmentRepository.saveAndFlush(
            TaskAssignment.create(
                tenantId, savedTask.getId(), branchId, staffMembershipId, hqId, now));

    return new Fixture(
        tenantId,
        branchId,
        assignment.getId(),
        hqId,
        staffId,
        managerId,
        hqEmail,
        staffEmail,
        managerEmail);
  }

  private void createUser(Long id, String email) {

    jdbc.update(
        """
        INSERT INTO users
          (id, email, display_name, status,
           email_verified_at, created_at, updated_at)
        VALUES (?, ?, 'Report Test User', 'ACTIVE',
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

  private String loginTenant(String email, Long tenantId) throws Exception {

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

    String accountAccess = JsonPath.read(login.getResponse().getContentAsString(), "$.accessToken");

    String refreshCookie =
        login.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
            .filter(value -> value.startsWith("refresh_token="))
            .findFirst()
            .orElseThrow();

    String refreshToken = refreshCookie.split(";", 2)[0].substring("refresh_token=".length());

    MvcResult selected =
        mockMvc
            .perform(
                withCsrf(
                    post("/api/auth/tenant-context")
                        .header(HttpHeaders.AUTHORIZATION, bearer(accountAccess))
                        .cookie(new Cookie("refresh_token", refreshToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            """
                            {"tenantId":"%s"}
                            """
                                .formatted(tenantId))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.scope").value("TENANT"))
            .andExpect(jsonPath("$.tenantId").value(tenantId.toString()))
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andReturn();

    return JsonPath.read(selected.getResponse().getContentAsString(), "$.accessToken");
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

  private Uploaded upload(Long assignmentId, String token) throws Exception {

    byte[] image = createPng();

    MockMultipartFile file = new MockMultipartFile("file", "report.png", "image/png", image);

    MvcResult result =
        mockMvc
            .perform(
                withCsrf(
                    multipart("/api/assignments/{assignmentId}/attachments", assignmentId)
                        .file(file)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").isNotEmpty())
            .andExpect(jsonPath("$.assignmentId").value(assignmentId.toString()))
            .andExpect(jsonPath("$.status").value("STAGED"))
            .andExpect(jsonPath("$.contentType").value("image/png"))
            .andExpect(jsonPath("$.sizeBytes").value(image.length))
            .andExpect(jsonPath("$.expiresAt").isNotEmpty())
            .andExpect(jsonPath("$.storageKey").doesNotExist())
            .andReturn();

    String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");

    String storageKey =
        jdbc.queryForObject(
            "SELECT storage_key FROM report_attachments WHERE id = ?",
            String.class,
            Long.valueOf(id));

    assertThat(storageKey).isNotBlank();

    return new Uploaded(id, storageKey, image);
  }

  private byte[] createPng() throws IOException {

    BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);

    try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {

      assertThat(ImageIO.write(image, "png", output)).isTrue();

      return output.toByteArray();

    } finally {

      image.flush();
    }
  }

  private String submit(
      Long assignmentId, String attachmentId, long assignmentVersion, int revision, String token)
      throws Exception {

    MvcResult result =
        mockMvc
            .perform(
                withCsrf(
                    post("/api/assignments/{assignmentId}/reports", assignmentId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            """
                            {
                              "memo":"Report integration test",
                              "attachmentIds":["%s"],
                              "assignmentVersion":%d
                            }
                            """
                                .formatted(attachmentId, assignmentVersion))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").isNotEmpty())
            .andExpect(jsonPath("$.status").value("SUBMITTED"))
            .andExpect(jsonPath("$.assignmentStatus").value("IN_REVIEW"))
            .andExpect(jsonPath("$.revisionNo").value(revision))
            .andExpect(jsonPath("$.version").value(0))
            .andReturn();

    return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
  }

  private void assertContent(Uploaded attachment, String token) throws Exception {

    mockMvc
        .perform(
            get("/api/attachments/{attachmentId}/content", attachment.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isOk())
        .andExpect(content().contentType("image/png"))
        .andExpect(content().bytes(attachment.bytes()))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"));
  }

  private void assertAssignment(Long id, String state, long version) {

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM task_assignments WHERE id = ?", String.class, id))
        .isEqualTo(state);

    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM task_assignments WHERE id = ?", Long.class, id))
        .isEqualTo(version);
  }

  private void assertReport(String id, String state, long version, int revision) {

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM reports WHERE id = ?", String.class, Long.valueOf(id)))
        .isEqualTo(state);

    assertThat(
            jdbc.queryForObject(
                "SELECT version FROM reports WHERE id = ?", Long.class, Long.valueOf(id)))
        .isEqualTo(version);

    assertThat(
            jdbc.queryForObject(
                "SELECT revision_no FROM reports WHERE id = ?", Integer.class, Long.valueOf(id)))
        .isEqualTo(revision);
  }

  private void assertAttachment(String id, String state, Long reportId) {

    Long attachmentId = Long.valueOf(id);

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM report_attachments WHERE id = ?", String.class, attachmentId))
        .isEqualTo(state);

    assertThat(
            jdbc.queryForObject(
                "SELECT report_id FROM report_attachments WHERE id = ?", Long.class, attachmentId))
        .isEqualTo(reportId);

    long expectedExpiryCount = "STAGED".equals(state) ? 1L : 0L;

    assertThat(
            jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM report_attachments
                WHERE id = ? AND expires_at IS NOT NULL
                """,
                Long.class,
                attachmentId))
        .isEqualTo(expectedExpiryCount);
  }

  private record Fixture(
      Long tenantId,
      Long branchId,
      Long assignmentId,
      Long hqId,
      Long staffId,
      Long managerId,
      String hqEmail,
      String staffEmail,
      String managerEmail) {}

  private record Uploaded(String id, String storageKey, byte[] bytes) {}

  @Test
  void crossTenantReadsAndMutationsAreRejected() throws Exception {

    Fixture owner = createFixture();
    Fixture foreign = createFixture();

    String staffToken = loginTenant(owner.staffEmail(), owner.tenantId());

    String foreignStaffToken = loginTenant(foreign.staffEmail(), foreign.tenantId());

    String foreignHqToken = loginTenant(foreign.hqEmail(), foreign.tenantId());

    Uploaded ownerFile = upload(owner.assignmentId(), staffToken);

    Uploaded foreignFile = upload(foreign.assignmentId(), foreignStaffToken);

    phaseBExpectError(
        phaseBSubmitRequest(owner.assignmentId(), foreignFile.id(), 0L, foreignStaffToken),
        404,
        "TASK_NOT_FOUND");

    String reportId = submit(owner.assignmentId(), ownerFile.id(), 0L, 1, staffToken);

    phaseBExpectError(
        get("/api/reports/{reportId}", reportId)
            .header(HttpHeaders.AUTHORIZATION, bearer(foreignHqToken)),
        404,
        "RPT_NOT_FOUND");

    phaseBExpectError(
        get("/api/attachments/{id}/content", ownerFile.id())
            .header(HttpHeaders.AUTHORIZATION, bearer(foreignHqToken)),
        404,
        "RPT_NOT_FOUND");

    phaseBExpectError(
        phaseBReviewRequest(reportId, "approve", 0L, foreignHqToken), 404, "RPT_NOT_FOUND");

    phaseBExpectError(
        phaseBReviewRequest(reportId, "reject", 0L, foreignHqToken), 404, "RPT_NOT_FOUND");

    phaseBExpectError(
        withCsrf(
            delete("/api/attachments/{id}", ownerFile.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(foreignStaffToken))),
        404,
        "RPT_NOT_FOUND");

    phaseBExpectError(
        phaseBSubmitRequest(foreign.assignmentId(), ownerFile.id(), 0L, foreignStaffToken),
        404,
        "RPT_NOT_FOUND");

    assertAssignment(owner.assignmentId(), "IN_REVIEW", 1L);
    assertReport(reportId, "SUBMITTED", 0L, 1);

    assertAttachment(ownerFile.id(), "ATTACHED", Long.valueOf(reportId));

    assertAssignment(foreign.assignmentId(), "ASSIGNED", 0L);
    assertAttachment(foreignFile.id(), "STAGED", null);

    phaseBAssertReportCount(owner, 1L);
    phaseBAssertReportCount(foreign, 0L);

    assertContent(ownerFile, staffToken);
    assertContent(foreignFile, foreignStaffToken);
  }

  @Test
  void unassignedStaffCannotSubmitEvenWithWrongVersion() throws Exception {

    Fixture owner = createFixture();
    Fixture other = createFixture();

    phaseBGrantMembership(owner.tenantId(), owner.branchId(), other.staffId(), "STAFF");

    String ownerToken = loginTenant(owner.staffEmail(), owner.tenantId());

    String otherToken = loginTenant(other.staffEmail(), owner.tenantId());

    Uploaded attachment = upload(owner.assignmentId(), ownerToken);

    phaseBExpectError(
        phaseBSubmitRequest(owner.assignmentId(), attachment.id(), 999L, otherToken),
        403,
        "TASK_ACCESS_DENIED");

    assertAssignment(owner.assignmentId(), "ASSIGNED", 0L);
    assertAttachment(attachment.id(), "STAGED", null);

    phaseBAssertReportCount(owner, 0L);

    assertContent(attachment, ownerToken);
  }

  @Test
  void otherBranchManagerCannotReviewOrRead() throws Exception {

    Fixture owner = createFixture();
    Fixture other = createFixture();

    Long otherBranchId = phaseBCreateBranch(owner.tenantId());

    phaseBGrantMembership(owner.tenantId(), otherBranchId, other.managerId(), "MANAGER");

    String staffToken = loginTenant(owner.staffEmail(), owner.tenantId());

    String managerToken = loginTenant(other.managerEmail(), owner.tenantId());

    Uploaded attachment = upload(owner.assignmentId(), staffToken);

    String reportId = submit(owner.assignmentId(), attachment.id(), 0L, 1, staffToken);

    phaseBExpectError(
        get("/api/reports/{reportId}", reportId)
            .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)),
        403,
        "TASK_ACCESS_DENIED");

    phaseBExpectError(
        get("/api/attachments/{id}/content", attachment.id())
            .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)),
        403,
        "TASK_ACCESS_DENIED");

    phaseBExpectError(
        phaseBReviewRequest(reportId, "approve", 999L, managerToken), 403, "TASK_ACCESS_DENIED");

    phaseBExpectError(
        phaseBReviewRequest(reportId, "reject", 999L, managerToken), 403, "TASK_ACCESS_DENIED");

    phaseBExpectError(
        get("/api/reports/review-queue")
            .param("branchId", owner.branchId().toString())
            .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)),
        403,
        "RPT_FORBIDDEN");

    mockMvc
        .perform(
            get("/api/reports/review-queue")
                .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(0));

    assertAssignment(owner.assignmentId(), "IN_REVIEW", 1L);
    assertReport(reportId, "SUBMITTED", 0L, 1);

    assertAttachment(attachment.id(), "ATTACHED", Long.valueOf(reportId));

    phaseBAssertReportCount(owner, 1L);

    assertContent(attachment, staffToken);
  }

  @Test
  void staffCannotReviewAndManagerCannotSubmit() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    Uploaded attachment = upload(fixture.assignmentId(), staffToken);

    phaseBExpectError(
        phaseBSubmitRequest(fixture.assignmentId(), attachment.id(), 999L, managerToken),
        403,
        "RPT_FORBIDDEN");

    phaseBExpectError(
        get("/api/attachments/{id}/content", attachment.id())
            .header(HttpHeaders.AUTHORIZATION, bearer(managerToken)),
        403,
        "RPT_FORBIDDEN");

    phaseBExpectError(
        withCsrf(
            delete("/api/attachments/{id}", attachment.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(managerToken))),
        403,
        "RPT_FORBIDDEN");

    assertAssignment(fixture.assignmentId(), "ASSIGNED", 0L);
    assertAttachment(attachment.id(), "STAGED", null);

    phaseBAssertReportCount(fixture, 0L);

    String reportId = submit(fixture.assignmentId(), attachment.id(), 0L, 1, staffToken);

    phaseBExpectError(
        phaseBReviewRequest(reportId, "approve", 999L, staffToken), 403, "RPT_FORBIDDEN");

    phaseBExpectError(
        phaseBReviewRequest(reportId, "reject", 999L, staffToken), 403, "RPT_FORBIDDEN");

    phaseBExpectError(
        get("/api/reports/review-queue").header(HttpHeaders.AUTHORIZATION, bearer(staffToken)),
        403,
        "RPT_FORBIDDEN");

    assertAssignment(fixture.assignmentId(), "IN_REVIEW", 1L);
    assertReport(reportId, "SUBMITTED", 0L, 1);

    assertAttachment(attachment.id(), "ATTACHED", Long.valueOf(reportId));

    phaseBAssertReportCount(fixture, 1L);

    assertContent(attachment, staffToken);
  }

  @Test
  void staleAssignmentVersionLeavesResubmissionUnchanged() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    Uploaded firstAttachment = upload(fixture.assignmentId(), staffToken);

    String firstReportId = submit(fixture.assignmentId(), firstAttachment.id(), 0L, 1, staffToken);

    mockMvc
        .perform(phaseBReviewRequest(firstReportId, "reject", 0L, managerToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("REJECTED"));

    Uploaded secondAttachment = upload(fixture.assignmentId(), staffToken);

    phaseBExpectError(
        phaseBSubmitRequest(fixture.assignmentId(), secondAttachment.id(), 0L, staffToken),
        409,
        "RPT_STATE_CONFLICT");

    assertAssignment(fixture.assignmentId(), "REJECTED", 2L);
    assertReport(firstReportId, "REJECTED", 1L, 1);

    assertAttachment(firstAttachment.id(), "ATTACHED", Long.valueOf(firstReportId));

    assertAttachment(secondAttachment.id(), "STAGED", null);

    phaseBAssertReportCount(fixture, 1L);

    assertContent(firstAttachment, staffToken);
    assertContent(secondAttachment, staffToken);
  }

  @Test
  void mismatchedReportVersionCannotApproveOrReject() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    Uploaded attachment = upload(fixture.assignmentId(), staffToken);

    String reportId = submit(fixture.assignmentId(), attachment.id(), 0L, 1, staffToken);

    phaseBExpectError(
        phaseBReviewRequest(reportId, "approve", 1L, managerToken), 409, "RPT_STATE_CONFLICT");

    phaseBExpectError(
        phaseBReviewRequest(reportId, "reject", 1L, managerToken), 409, "RPT_STATE_CONFLICT");

    assertAssignment(fixture.assignmentId(), "IN_REVIEW", 1L);
    assertReport(reportId, "SUBMITTED", 0L, 1);

    assertAttachment(attachment.id(), "ATTACHED", Long.valueOf(reportId));

    phaseBAssertReportCount(fixture, 1L);

    assertContent(attachment, staffToken);
  }

  @Test
  void attachedFileCannotBeDeletedOrReused() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    Uploaded attachment = upload(fixture.assignmentId(), staffToken);

    String reportId = submit(fixture.assignmentId(), attachment.id(), 0L, 1, staffToken);

    mockMvc
        .perform(phaseBReviewRequest(reportId, "reject", 0L, managerToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("REJECTED"));

    phaseBExpectError(
        withCsrf(
            delete("/api/attachments/{id}", attachment.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(staffToken))),
        409,
        "RPT_ATTACHMENT_CONFLICT");

    phaseBExpectError(
        phaseBSubmitRequest(fixture.assignmentId(), attachment.id(), 2L, staffToken),
        409,
        "RPT_ATTACHMENT_CONFLICT");

    assertAssignment(fixture.assignmentId(), "REJECTED", 2L);
    assertReport(reportId, "REJECTED", 1L, 1);

    assertAttachment(attachment.id(), "ATTACHED", Long.valueOf(reportId));

    phaseBAssertReportCount(fixture, 1L);

    assertContent(attachment, staffToken);
  }

  @org.springframework.beans.factory.annotation.Autowired
  private org.springframework.jdbc.core.JdbcTemplate phaseBJdbc;

  private void phaseBAssertReportCount(Fixture fixture, long expected) {

    Long count =
        phaseBJdbc.queryForObject(
            "SELECT COUNT(*) FROM reports WHERE tenant_id = ? AND assignment_id = ?",
            Long.class,
            fixture.tenantId(),
            fixture.assignmentId());

    org.assertj.core.api.Assertions.assertThat(count).isEqualTo(expected);
  }

  private Long phaseBCreateBranch(Long tenantId) {

    String name = "Report isolation branch";

    phaseBJdbc.update(
        """
        INSERT INTO branches
            (tenant_id, name, status, created_at, updated_at)
        VALUES (?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        name);

    return phaseBJdbc.queryForObject(
        "SELECT id FROM branches WHERE tenant_id = ? AND name = ?", Long.class, tenantId, name);
  }

  private void phaseBGrantMembership(Long tenantId, Long branchId, Long userId, String branchRole) {

    phaseBJdbc.update(
        """
        INSERT INTO tenant_memberships
            (tenant_id, user_id, role, status, joined_at, created_at, updated_at)
        VALUES (?, ?, 'MEMBER', 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        userId);

    Long membershipId =
        phaseBJdbc.queryForObject(
            "SELECT id FROM tenant_memberships WHERE tenant_id = ? AND user_id = ?",
            Long.class,
            tenantId,
            userId);

    phaseBJdbc.update(
        """
        INSERT INTO branch_memberships
            (tenant_id, branch_id, tenant_membership_id,
             role, status, assigned_at, created_at, updated_at)
        VALUES (?, ?, ?, ?, 'ACTIVE',
                UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
        """,
        tenantId,
        branchId,
        membershipId,
        branchRole);
  }

  private org.springframework.test.web.servlet.RequestBuilder phaseBSubmitRequest(
      Long assignmentId, String attachmentId, long version, String token) throws Exception {

    String body =
        """
        {
          "memo": "Report integration security validation",
          "attachmentIds": ["%s"],
          "assignmentVersion": %d
        }
        """
            .formatted(attachmentId, version);

    return withCsrf(
        post("/api/assignments/{assignmentId}/reports", assignmentId)
            .header(HttpHeaders.AUTHORIZATION, bearer(token))
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private org.springframework.test.web.servlet.RequestBuilder phaseBReviewRequest(
      String reportId, String operation, long version, String token) throws Exception {

    String body =
        operation.equals("reject")
            ? """
              {"version": %d, "reason": "Integration test rejection"}
              """
                .formatted(version)
            : """
              {"version": %d}
              """
                .formatted(version);

    return withCsrf(
        post("/api/reports/{reportId}/{operation}", reportId, operation)
            .header(HttpHeaders.AUTHORIZATION, bearer(token))
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private void phaseBExpectError(
      org.springframework.test.web.servlet.RequestBuilder request,
      int expectedStatus,
      String expectedCode)
      throws Exception {

    mockMvc
        .perform(request)
        .andExpect(status().is(expectedStatus))
        .andExpect(jsonPath("$.code").value(expectedCode));
  }

  @Test
  void concurrentSubmissionsCreateExactlyOneReport() throws Exception {

    Fixture fixture = createFixture();

    String token = loginTenant(fixture.staffEmail(), fixture.tenantId());

    Uploaded first = upload(fixture.assignmentId(), token);
    Uploaded second = upload(fixture.assignmentId(), token);

    var results =
        phaseCRace(
            phaseBSubmitRequest(fixture.assignmentId(), first.id(), 0L, token),
            phaseBSubmitRequest(fixture.assignmentId(), second.id(), 0L, token));

    var firstResult = results.get(0);
    var secondResult = results.get(1);

    org.assertj.core.api.Assertions.assertThat(
            java.util.List.of(
                firstResult.getResponse().getStatus(), secondResult.getResponse().getStatus()))
        .containsExactlyInAnyOrder(201, 409);

    boolean firstWon = firstResult.getResponse().getStatus() == 201;

    var winnerResult = firstWon ? firstResult : secondResult;
    var loserResult = firstWon ? secondResult : firstResult;

    Uploaded winner = firstWon ? first : second;
    Uploaded loser = firstWon ? second : first;

    jsonPath("$.code").value("RPT_STATE_CONFLICT").match(loserResult);

    phaseBAssertReportCount(fixture, 1L);

    String reportId = phaseCOnlyReportId(fixture);

    jsonPath("$.id").value(reportId).match(winnerResult);
    jsonPath("$.status").value("SUBMITTED").match(winnerResult);
    jsonPath("$.assignmentStatus").value("IN_REVIEW").match(winnerResult);

    assertAssignment(fixture.assignmentId(), "IN_REVIEW", 1L);
    assertReport(reportId, "SUBMITTED", 0L, 1);

    assertAttachment(winner.id(), "ATTACHED", Long.valueOf(reportId));

    assertAttachment(loser.id(), "STAGED", null);

    assertContent(winner, token);
    assertContent(loser, token);
  }

  @Test
  void concurrentApprovalAndRejectionAllowExactlyOneSuccess() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    String hqToken = loginTenant(fixture.hqEmail(), fixture.tenantId());

    Uploaded attachment = upload(fixture.assignmentId(), staffToken);

    String reportId = submit(fixture.assignmentId(), attachment.id(), 0L, 1, staffToken);

    var results =
        phaseCRace(
            phaseBReviewRequest(reportId, "approve", 0L, hqToken),
            phaseBReviewRequest(reportId, "reject", 0L, managerToken));

    var approvalResult = results.get(0);
    var rejectionResult = results.get(1);

    org.assertj.core.api.Assertions.assertThat(
            java.util.List.of(
                approvalResult.getResponse().getStatus(),
                rejectionResult.getResponse().getStatus()))
        .containsExactlyInAnyOrder(200, 409);

    boolean approved = approvalResult.getResponse().getStatus() == 200;

    String expectedStatus = approved ? "APPROVED" : "REJECTED";

    var winnerResult = approved ? approvalResult : rejectionResult;
    var loserResult = approved ? rejectionResult : approvalResult;

    jsonPath("$.status").value(expectedStatus).match(winnerResult);

    jsonPath("$.assignmentStatus").value(expectedStatus).match(winnerResult);

    jsonPath("$.version").value(1).match(winnerResult);

    jsonPath("$.code").value("RPT_STATE_CONFLICT").match(loserResult);

    assertAssignment(fixture.assignmentId(), expectedStatus, 2L);

    assertReport(reportId, expectedStatus, 1L, 1);

    assertAttachment(attachment.id(), "ATTACHED", Long.valueOf(reportId));

    phaseBAssertReportCount(fixture, 1L);

    assertContent(attachment, staffToken);
  }

  @Test
  void concurrentSubmissionAndAttachmentDeletionPreserveConsistency() throws Exception {

    Fixture fixture = createFixture();

    String token = loginTenant(fixture.staffEmail(), fixture.tenantId());

    Uploaded attachment = upload(fixture.assignmentId(), token);

    var submissionRequest = phaseBSubmitRequest(fixture.assignmentId(), attachment.id(), 0L, token);

    var deletionRequest =
        withCsrf(
            delete("/api/attachments/{id}", attachment.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(token)));

    var results = phaseCRace(submissionRequest, deletionRequest);

    var submissionResult = results.get(0);
    var deletionResult = results.get(1);

    int submissionStatus = submissionResult.getResponse().getStatus();
    int deletionStatus = deletionResult.getResponse().getStatus();

    if (submissionStatus == 201) {

      org.assertj.core.api.Assertions.assertThat(deletionStatus).isEqualTo(409);

      jsonPath("$.code").value("RPT_ATTACHMENT_CONFLICT").match(deletionResult);

      phaseBAssertReportCount(fixture, 1L);

      String reportId = phaseCOnlyReportId(fixture);

      jsonPath("$.id").value(reportId).match(submissionResult);

      assertAssignment(fixture.assignmentId(), "IN_REVIEW", 1L);
      assertReport(reportId, "SUBMITTED", 0L, 1);

      assertAttachment(attachment.id(), "ATTACHED", Long.valueOf(reportId));

      assertContent(attachment, token);

    } else {

      org.assertj.core.api.Assertions.assertThat(submissionStatus).isEqualTo(404);

      org.assertj.core.api.Assertions.assertThat(deletionStatus).isEqualTo(204);

      jsonPath("$.code").value("RPT_NOT_FOUND").match(submissionResult);

      assertAssignment(fixture.assignmentId(), "ASSIGNED", 0L);

      phaseBAssertReportCount(fixture, 0L);

      Long remainingRows =
          phaseBJdbc.queryForObject(
              "SELECT COUNT(*) FROM report_attachments WHERE tenant_id = ? AND id = ?",
              Long.class,
              fixture.tenantId(),
              Long.valueOf(attachment.id()));

      org.assertj.core.api.Assertions.assertThat(remainingRows).isZero();

      phaseBExpectError(
          get("/api/attachments/{id}/content", attachment.id())
              .header(HttpHeaders.AUTHORIZATION, bearer(token)),
          404,
          "RPT_NOT_FOUND");

      org.assertj.core.api.Assertions.assertThatThrownBy(
              () -> {
                try (var stream = phaseCStorage.open(attachment.storageKey())) {
                  stream.read();
                }
              })
          .isInstanceOf(java.nio.file.NoSuchFileException.class);
    }
  }

  @org.springframework.beans.factory.annotation.Autowired
  private com.sisa.domain.report.storage.FileStorage phaseCStorage;

  private String phaseCOnlyReportId(Fixture fixture) {

    Long id =
        phaseBJdbc.queryForObject(
            "SELECT id FROM reports WHERE tenant_id = ? AND assignment_id = ?",
            Long.class,
            fixture.tenantId(),
            fixture.assignmentId());

    org.assertj.core.api.Assertions.assertThat(id).isNotNull();

    return id.toString();
  }

  private java.util.List<org.springframework.test.web.servlet.MvcResult> phaseCRace(
      org.springframework.test.web.servlet.RequestBuilder first,
      org.springframework.test.web.servlet.RequestBuilder second)
      throws Exception {

    var executor = java.util.concurrent.Executors.newFixedThreadPool(2);

    var ready = new java.util.concurrent.CountDownLatch(2);

    var start = new java.util.concurrent.CountDownLatch(1);

    try {

      var firstFuture = executor.submit(() -> phaseCExecute(first, ready, start));

      var secondFuture = executor.submit(() -> phaseCExecute(second, ready, start));

      org.assertj.core.api.Assertions.assertThat(
              ready.await(15, java.util.concurrent.TimeUnit.SECONDS))
          .as("Both HTTP request workers must be ready")
          .isTrue();

      start.countDown();

      var firstResult = firstFuture.get(60, java.util.concurrent.TimeUnit.SECONDS);

      var secondResult = secondFuture.get(60, java.util.concurrent.TimeUnit.SECONDS);

      return java.util.List.of(firstResult, secondResult);

    } finally {

      start.countDown();
      executor.shutdownNow();

      org.assertj.core.api.Assertions.assertThat(
              executor.awaitTermination(15, java.util.concurrent.TimeUnit.SECONDS))
          .as("Concurrent test workers must terminate")
          .isTrue();
    }
  }

  private org.springframework.test.web.servlet.MvcResult phaseCExecute(
      org.springframework.test.web.servlet.RequestBuilder request,
      java.util.concurrent.CountDownLatch ready,
      java.util.concurrent.CountDownLatch start)
      throws Exception {

    ready.countDown();

    if (!start.await(15, java.util.concurrent.TimeUnit.SECONDS)) {

      throw new IllegalStateException("Concurrent request start timeout");
    }

    return mockMvc.perform(request).andReturn();
  }

  @Test
  void outerRollbackRestoresInitialSubmissionAndAttachment() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    Uploaded attachment = upload(fixture.assignmentId(), staffToken);

    var request = phaseBSubmitRequest(fixture.assignmentId(), attachment.id(), 0L, staffToken);

    phaseDExecuteThenRollback(
        request,
        result -> {
          status().isCreated().match(result);

          phaseBAssertReportCount(fixture, 1L);

          String reportId = phaseCOnlyReportId(fixture);

          jsonPath("$.id").value(reportId).match(result);

          phaseDAssertFlushedState(
              fixture, reportId, attachment, "IN_REVIEW", 1L, "SUBMITTED", 0L, 1);
        });

    phaseBAssertReportCount(fixture, 0L);

    assertAssignment(fixture.assignmentId(), "ASSIGNED", 0L);

    assertAttachment(attachment.id(), "STAGED", null);

    assertContent(attachment, staffToken);

    // 같은 첨부파일로 재시도할 수 있어야 한다.
    String committedReportId = submit(fixture.assignmentId(), attachment.id(), 0L, 1, staffToken);

    phaseBAssertReportCount(fixture, 1L);

    assertAssignment(fixture.assignmentId(), "IN_REVIEW", 1L);

    assertReport(committedReportId, "SUBMITTED", 0L, 1);

    assertAttachment(attachment.id(), "ATTACHED", Long.valueOf(committedReportId));
  }

  @Test
  void outerRollbackRestoresResubmissionAndPreviousRevision() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    Uploaded firstAttachment = upload(fixture.assignmentId(), staffToken);

    String firstReportId = submit(fixture.assignmentId(), firstAttachment.id(), 0L, 1, staffToken);

    mockMvc
        .perform(phaseBReviewRequest(firstReportId, "reject", 0L, managerToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("REJECTED"));

    Uploaded secondAttachment = upload(fixture.assignmentId(), staffToken);

    var request =
        phaseBSubmitRequest(fixture.assignmentId(), secondAttachment.id(), 2L, staffToken);

    phaseDExecuteThenRollback(
        request,
        result -> {
          status().isCreated().match(result);

          phaseBAssertReportCount(fixture, 2L);

          Long newId =
              phaseBJdbc.queryForObject(
                  """
                  SELECT id FROM reports
                  WHERE tenant_id = ?
                    AND assignment_id = ?
                    AND revision_no = 2
                  """,
                  Long.class,
                  fixture.tenantId(),
                  fixture.assignmentId());

          org.assertj.core.api.Assertions.assertThat(newId).isNotNull();

          String secondReportId = newId.toString();

          jsonPath("$.id").value(secondReportId).match(result);

          phaseDAssertFlushedState(
              fixture, secondReportId, secondAttachment, "IN_REVIEW", 3L, "SUBMITTED", 0L, 2);

          assertReport(firstReportId, "REJECTED", 1L, 1);
        });

    // 신규 회차는 없어지고 기존 반려 회차만 보존된다.
    phaseBAssertReportCount(fixture, 1L);

    assertAssignment(fixture.assignmentId(), "REJECTED", 2L);

    assertReport(firstReportId, "REJECTED", 1L, 1);

    assertAttachment(firstAttachment.id(), "ATTACHED", Long.valueOf(firstReportId));

    assertAttachment(secondAttachment.id(), "STAGED", null);

    assertContent(firstAttachment, staffToken);
    assertContent(secondAttachment, staffToken);

    // 정상 재시도 시 회차 2가 생성되어야 한다.
    String committedReportId =
        submit(fixture.assignmentId(), secondAttachment.id(), 2L, 2, staffToken);

    phaseBAssertReportCount(fixture, 2L);

    assertAssignment(fixture.assignmentId(), "IN_REVIEW", 3L);

    assertReport(committedReportId, "SUBMITTED", 0L, 2);

    assertReport(firstReportId, "REJECTED", 1L, 1);

    assertAttachment(secondAttachment.id(), "ATTACHED", Long.valueOf(committedReportId));
  }

  @Test
  void outerRollbackRestoresApprovalAndRejection() throws Exception {

    Fixture fixture = createFixture();

    String staffToken = loginTenant(fixture.staffEmail(), fixture.tenantId());

    String managerToken = loginTenant(fixture.managerEmail(), fixture.tenantId());

    String hqToken = loginTenant(fixture.hqEmail(), fixture.tenantId());

    Uploaded attachment = upload(fixture.assignmentId(), staffToken);

    String reportId = submit(fixture.assignmentId(), attachment.id(), 0L, 1, staffToken);

    phaseDExecuteThenRollback(
        phaseBReviewRequest(reportId, "approve", 0L, hqToken),
        result -> {
          status().isOk().match(result);

          jsonPath("$.status").value("APPROVED").match(result);
          jsonPath("$.version").value(1).match(result);

          phaseDAssertFlushedState(
              fixture, reportId, attachment, "APPROVED", 2L, "APPROVED", 1L, 1);
        });

    phaseDAssertReviewRestored(fixture, reportId, attachment, staffToken);

    phaseDExecuteThenRollback(
        phaseBReviewRequest(reportId, "reject", 0L, managerToken),
        result -> {
          status().isOk().match(result);

          jsonPath("$.status").value("REJECTED").match(result);
          jsonPath("$.version").value(1).match(result);

          phaseDAssertFlushedState(
              fixture, reportId, attachment, "REJECTED", 2L, "REJECTED", 1L, 1);
        });

    phaseDAssertReviewRestored(fixture, reportId, attachment, staffToken);

    // 두 번의 롤백 후에도 정상 승인이 가능해야 한다.
    mockMvc
        .perform(phaseBReviewRequest(reportId, "approve", 0L, hqToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("APPROVED"))
        .andExpect(jsonPath("$.version").value(1));

    assertAssignment(fixture.assignmentId(), "APPROVED", 2L);

    assertReport(reportId, "APPROVED", 1L, 1);

    assertContent(attachment, staffToken);
  }

  @org.springframework.beans.factory.annotation.Autowired
  private org.springframework.transaction.PlatformTransactionManager phaseDTransactionManager;

  @FunctionalInterface
  private interface PhaseDVerification {

    void verify(org.springframework.test.web.servlet.MvcResult result) throws Exception;
  }

  private void phaseDExecuteThenRollback(
      org.springframework.test.web.servlet.RequestBuilder request,
      PhaseDVerification verification) {

    var template =
        new org.springframework.transaction.support.TransactionTemplate(phaseDTransactionManager);

    template.executeWithoutResult(
        transaction -> {
          org.assertj.core.api.Assertions.assertThat(transaction.isNewTransaction()).isTrue();

          try {

            var result = mockMvc.perform(request).andReturn();

            org.assertj.core.api.Assertions.assertThat(
                    org.springframework.transaction.support.TransactionSynchronizationManager
                        .isActualTransactionActive())
                .isTrue();

            verification.verify(result);

            transaction.setRollbackOnly();

          } catch (Exception e) {

            throw new IllegalStateException("Transactional workflow verification failed", e);
          }
        });
  }

  private void phaseDAssertFlushedState(
      Fixture fixture,
      String reportId,
      Uploaded attachment,
      String assignmentStatus,
      long assignmentVersion,
      String reportStatus,
      long reportVersion,
      int revision) {

    Long assignmentCount =
        phaseBJdbc.queryForObject(
            """
            SELECT COUNT(*) FROM task_assignments
            WHERE tenant_id = ?
              AND id = ?
              AND status = ?
              AND version = ?
            """,
            Long.class,
            fixture.tenantId(),
            fixture.assignmentId(),
            assignmentStatus,
            assignmentVersion);

    org.assertj.core.api.Assertions.assertThat(assignmentCount)
        .as("Flushed assignment state")
        .isEqualTo(1L);

    Long reportCount =
        phaseBJdbc.queryForObject(
            """
            SELECT COUNT(*) FROM reports
            WHERE tenant_id = ?
              AND id = ?
              AND assignment_id = ?
              AND status = ?
              AND version = ?
              AND revision_no = ?
            """,
            Long.class,
            fixture.tenantId(),
            Long.valueOf(reportId),
            fixture.assignmentId(),
            reportStatus,
            reportVersion,
            revision);

    org.assertj.core.api.Assertions.assertThat(reportCount)
        .as("Flushed report state")
        .isEqualTo(1L);

    Long attachmentCount =
        phaseBJdbc.queryForObject(
            """
            SELECT COUNT(*) FROM report_attachments
            WHERE tenant_id = ?
              AND id = ?
              AND assignment_id = ?
              AND report_id = ?
              AND status = 'ATTACHED'
              AND expires_at IS NULL
            """,
            Long.class,
            fixture.tenantId(),
            Long.valueOf(attachment.id()),
            fixture.assignmentId(),
            Long.valueOf(reportId));

    org.assertj.core.api.Assertions.assertThat(attachmentCount)
        .as("Flushed attachment state")
        .isEqualTo(1L);
  }

  private void phaseDAssertReviewRestored(
      Fixture fixture, String reportId, Uploaded attachment, String staffToken) throws Exception {

    phaseBAssertReportCount(fixture, 1L);

    assertAssignment(fixture.assignmentId(), "IN_REVIEW", 1L);

    assertReport(reportId, "SUBMITTED", 0L, 1);

    assertAttachment(attachment.id(), "ATTACHED", Long.valueOf(reportId));

    Long unreviewed =
        phaseBJdbc.queryForObject(
            """
            SELECT COUNT(*) FROM reports
            WHERE tenant_id = ?
              AND id = ?
              AND reviewed_by IS NULL
              AND reviewed_at IS NULL
              AND rejection_reason IS NULL
            """,
            Long.class,
            fixture.tenantId(),
            Long.valueOf(reportId));

    org.assertj.core.api.Assertions.assertThat(unreviewed)
        .as("Review metadata must also be rolled back")
        .isEqualTo(1L);

    assertContent(attachment, staffToken);
  }

  @org.springframework.beans.factory.annotation.Autowired
  private com.sisa.domain.report.service.AttachmentCleanupJob phase5CleanupJob;

  @Test
  void cleanupDeletesExpiredFilesAcrossTenantsAndPreservesValidFiles() throws Exception {

    Fixture first = createFixture();
    Fixture second = createFixture();

    String firstToken = loginTenant(first.staffEmail(), first.tenantId());

    String secondToken = loginTenant(second.staffEmail(), second.tenantId());

    Uploaded firstExpired = upload(first.assignmentId(), firstToken);

    Uploaded firstValid = upload(first.assignmentId(), firstToken);

    Uploaded secondExpired = upload(second.assignmentId(), secondToken);

    Uploaded secondAttached = upload(second.assignmentId(), secondToken);

    String reportId = submit(second.assignmentId(), secondAttached.id(), 0L, 1, secondToken);

    phase5Expire(first, firstExpired);
    phase5Expire(second, secondExpired);

    // 기존 트랜잭션 내부에서는 파일 정리를 시작할 수 없다.
    var transaction =
        new org.springframework.transaction.support.TransactionTemplate(phaseDTransactionManager);

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> phase5CleanupJob.cleanupExpiredAttachments()))
        .isInstanceOf(IllegalStateException.class);

    phase5AssertFilePresent(firstExpired);
    phase5AssertFilePresent(secondExpired);

    // 실제 Spring Bean으로 시스템 정리 실행.
    var result = phase5CleanupJob.cleanupExpiredAttachments();

    org.assertj.core.api.Assertions.assertThat(result.scanned()).isEqualTo(2);

    org.assertj.core.api.Assertions.assertThat(result.deleted()).isEqualTo(2);

    org.assertj.core.api.Assertions.assertThat(result.failed()).isZero();

    org.assertj.core.api.Assertions.assertThat(result.skipped()).isZero();

    phase5AssertRemoved(first, firstExpired, firstToken);
    phase5AssertRemoved(second, secondExpired, secondToken);

    assertAssignment(first.assignmentId(), "ASSIGNED", 0L);
    assertAssignment(second.assignmentId(), "IN_REVIEW", 1L);

    phaseBAssertReportCount(first, 0L);
    phaseBAssertReportCount(second, 1L);

    assertAttachment(firstValid.id(), "STAGED", null);

    assertAttachment(secondAttached.id(), "ATTACHED", Long.valueOf(reportId));

    assertReport(reportId, "SUBMITTED", 0L, 1);

    assertContent(firstValid, firstToken);
    assertContent(secondAttached, secondToken);

    var repeated = phase5CleanupJob.cleanupExpiredAttachments();

    org.assertj.core.api.Assertions.assertThat(repeated.scanned()).isZero();

    org.assertj.core.api.Assertions.assertThat(repeated.deleted()).isZero();
  }

  @Test
  void concurrentCleanupExecutionsDeleteExpiredAttachmentOnlyOnce() throws Exception {

    Fixture fixture = createFixture();

    String token = loginTenant(fixture.staffEmail(), fixture.tenantId());

    Uploaded expired = upload(fixture.assignmentId(), token);

    phase5Expire(fixture, expired);

    var executor = java.util.concurrent.Executors.newFixedThreadPool(2);

    var ready = new java.util.concurrent.CountDownLatch(2);

    var start = new java.util.concurrent.CountDownLatch(1);

    java.util.concurrent.Callable<com.sisa.domain.report.service.AttachmentCleanupJob.CleanupResult>
        cleanup =
            () -> {
              ready.countDown();

              if (!start.await(15, java.util.concurrent.TimeUnit.SECONDS)) {

                throw new IllegalStateException("Cleanup start timeout");
              }

              return phase5CleanupJob.cleanupExpiredAttachments();
            };

    try {

      var firstFuture = executor.submit(cleanup);
      var secondFuture = executor.submit(cleanup);

      org.assertj.core.api.Assertions.assertThat(
              ready.await(15, java.util.concurrent.TimeUnit.SECONDS))
          .isTrue();

      start.countDown();

      var first = firstFuture.get(60, java.util.concurrent.TimeUnit.SECONDS);

      var second = secondFuture.get(60, java.util.concurrent.TimeUnit.SECONDS);

      org.assertj.core.api.Assertions.assertThat(first.deleted() + second.deleted()).isEqualTo(1);

      org.assertj.core.api.Assertions.assertThat(first.failed() + second.failed()).isZero();

      org.assertj.core.api.Assertions.assertThat(first.scanned() + second.scanned())
          .isBetween(1, 2);

      org.assertj.core.api.Assertions.assertThat(first.skipped() + second.skipped())
          .isEqualTo(first.scanned() + second.scanned() - 1);

      phase5AssertRemoved(fixture, expired, token);

      assertAssignment(fixture.assignmentId(), "ASSIGNED", 0L);

      phaseBAssertReportCount(fixture, 0L);

    } finally {

      start.countDown();
      executor.shutdownNow();

      org.assertj.core.api.Assertions.assertThat(
              executor.awaitTermination(15, java.util.concurrent.TimeUnit.SECONDS))
          .isTrue();
    }
  }

  private void phase5Expire(Fixture fixture, Uploaded attachment) {

    int updated =
        phaseBJdbc.update(
            """
            UPDATE report_attachments
            SET expires_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND
            WHERE tenant_id = ?
              AND assignment_id = ?
              AND id = ?
              AND status = 'STAGED'
              AND report_id IS NULL
            """,
            fixture.tenantId(),
            fixture.assignmentId(),
            Long.valueOf(attachment.id()));

    org.assertj.core.api.Assertions.assertThat(updated).isEqualTo(1);
  }

  private void phase5AssertFilePresent(Uploaded attachment) throws Exception {

    try (var stream = phaseCStorage.open(attachment.storageKey())) {

      org.assertj.core.api.Assertions.assertThat(stream.readAllBytes())
          .isEqualTo(attachment.bytes());
    }
  }

  private void phase5AssertRemoved(Fixture fixture, Uploaded attachment, String token)
      throws Exception {

    Long remaining =
        phaseBJdbc.queryForObject(
            """
            SELECT COUNT(*) FROM report_attachments
            WHERE tenant_id = ? AND id = ?
            """,
            Long.class,
            fixture.tenantId(),
            Long.valueOf(attachment.id()));

    org.assertj.core.api.Assertions.assertThat(remaining).isZero();

    phaseBExpectError(
        get("/api/attachments/{id}/content", attachment.id())
            .header(HttpHeaders.AUTHORIZATION, bearer(token)),
        404,
        "RPT_NOT_FOUND");

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> {
              try (var stream = phaseCStorage.open(attachment.storageKey())) {
                stream.read();
              }
            })
        .isInstanceOf(java.nio.file.NoSuchFileException.class);
  }
}
