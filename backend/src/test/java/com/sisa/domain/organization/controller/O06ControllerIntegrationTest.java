package com.sisa.domain.organization.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class O06ControllerIntegrationTest {
  private static final LocalDateTime SINCE = LocalDateTime.of(2026, 12, 15, 9, 0);

  @Autowired private MockMvc mvc;
  @Autowired private JwtTokenProvider jwt;
  @Autowired private TenantRepository tenants;
  @Autowired private UserRepository users;
  @Autowired private TenantMembershipRepository memberships;
  @Autowired private BranchRepository branches;
  @Autowired private BranchMembershipRepository assignments;

  private Tenant tenant;
  private User admin;
  private Branch branch;

  @BeforeEach
  void setUp() {
    tenant = tenants.save(Tenant.create("A会社"));
    admin = createUser("admin@example.com");
    join(admin, TenantRole.HQ_ADMIN);
    branch = branches.save(Branch.create(tenant.getId(), "新宿店", "東京都新宿区"));
  }

  @Test
  void createsBranchAndRejectsDuplicateName() throws Exception {
    mvc.perform(
            write(
                post("/api/branches"),
                admin,
                """
            {"name":" 渋谷店 ","address":"東京都渋谷区"}
            """))
        .andExpect(status().isCreated())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.id").isString())
        .andExpect(jsonPath("$.name").value("渋谷店"))
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    mvc.perform(
            write(
                post("/api/branches"),
                admin,
                """
            {"name":"渋谷店"}
            """))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ORG_BRANCH_CONFLICT"));
  }

  @Test
  void listsOnlySelectedCompanyBranchesAndReturnsStablePageFields() throws Exception {
    branches.save(Branch.create(tenant.getId(), "渋谷店", null));
    Tenant otherTenant = tenants.save(Tenant.create("B会社"));
    Branch foreign = branches.save(Branch.create(otherTenant.getId(), "名古屋店", null));
    mvc.perform(
            get("/api/branches")
                .header(HttpHeaders.AUTHORIZATION, tenantToken(admin))
                .param("tenantId", otherTenant.getId().toString())
                .param("size", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(branch.getId().toString()))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(1))
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.totalPages").value(2));
    mvc.perform(
            get("/api/branches/{branchId}", branch.getId())
                .header(HttpHeaders.AUTHORIZATION, tenantToken(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.address").value("東京都新宿区"));
    mvc.perform(
            get("/api/branches/{branchId}", foreign.getId())
                .header(HttpHeaders.AUTHORIZATION, tenantToken(admin)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }

  @Test
  void distinguishesOmittedNullAndChangedAddress() throws Exception {
    mvc.perform(
            write(
                patch("/api/branches/{branchId}", branch.getId()),
                admin,
                """
            {"name":"新宿本店"}
            """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.address").value("東京都新宿区"));
    mvc.perform(
            write(
                patch("/api/branches/{branchId}", branch.getId()),
                admin,
                """
            {"name":"新宿本店","address":null}
            """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.address").isEmpty());
    mvc.perform(
            write(
                patch("/api/branches/{branchId}", branch.getId()),
                admin,
                """
            {"name":"新宿本店","address":"新住所"}
            """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.address").value("新住所"));
  }

  @Test
  void managerCanListStaffOnlyWithinManagedBranch() throws Exception {
    Branch other = branches.save(Branch.create(tenant.getId(), "渋谷店", null));
    User manager = createUser("manager@example.com");
    assign(join(manager, TenantRole.MEMBER), branch, BranchRole.MANAGER);
    User staff = createUser("staff@example.com");
    TenantMembership staffMembership = join(staff, TenantRole.MEMBER);
    assign(staffMembership, branch, BranchRole.STAFF);
    assign(staffMembership, other, BranchRole.STAFF);

    mvc.perform(
            get("/api/memberships")
                .header(HttpHeaders.AUTHORIZATION, tenantToken(manager))
                .param("branchId", branch.getId().toString())
                .param("size", "1"))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.totalElements").value(2))
        .andExpect(jsonPath("$.items.length()").value(1));
    mvc.perform(get("/api/memberships").header(HttpHeaders.AUTHORIZATION, tenantToken(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(3));
    mvc.perform(
            get("/api/memberships")
                .header(HttpHeaders.AUTHORIZATION, tenantToken(staff))
                .param("branchId", branch.getId().toString()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_FORBIDDEN"));
    mvc.perform(
            get("/api/memberships")
                .header(HttpHeaders.AUTHORIZATION, tenantToken(manager))
                .param("branchId", other.getId().toString()))
        .andExpect(status().isForbidden());
    mvc.perform(
            write(
                patch("/api/branches/{branchId}", branch.getId()),
                staff,
                """
            {"name":"変更不可"}
            """))
        .andExpect(status().isForbidden());
  }

  @Test
  void rejectsMissingScopeCsrfAndInvalidInput() throws Exception {
    mvc.perform(get("/api/branches")).andExpect(status().isUnauthorized());
    mvc.perform(
            get("/api/branches")
                .header(HttpHeaders.AUTHORIZATION, bearer(admin, TenantContext.account())))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/branches")
                .header(HttpHeaders.AUTHORIZATION, tenantToken(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"渋谷店\"}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            write(
                post("/api/branches"),
                admin,
                """
            {"name":"  "}
            """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));
    mvc.perform(
            get("/api/memberships")
                .header(HttpHeaders.AUTHORIZATION, tenantToken(admin))
                .param("size", "0"))
        .andExpect(status().isBadRequest());
  }

  private User createUser(String email) {
    return users.save(User.createVerified(email, "社員", SINCE));
  }

  private TenantMembership join(User user, TenantRole role) {
    return memberships.save(TenantMembership.join(tenant.getId(), user.getId(), role, SINCE));
  }

  private void assign(TenantMembership membership, Branch assignedBranch, BranchRole role) {
    assignments.save(
        BranchMembership.assign(
            tenant.getId(), assignedBranch.getId(), membership.getId(), role, SINCE));
  }

  private MockHttpServletRequestBuilder write(
      MockHttpServletRequestBuilder request, User user, String body) {
    return request
        .header(HttpHeaders.AUTHORIZATION, tenantToken(user))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .with(csrf().asHeader());
  }

  private String tenantToken(User user) {
    return bearer(user, TenantContext.tenant(tenant.getId()));
  }

  private String bearer(User user, TenantContext context) {
    return "Bearer "
        + jwt.issueAccessToken(user.getId(), new AccessTokenContext(context, UUID.randomUUID()))
            .tokenValue();
  }
}
