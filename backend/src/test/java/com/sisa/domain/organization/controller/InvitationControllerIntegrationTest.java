package com.sisa.domain.organization.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.organization.dto.response.InvitationResponse;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.InvitationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.InvitationRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.organization.service.InvitationService;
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
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class InvitationControllerIntegrationTest {
  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 15, 9, 0);
  private static final String HQ_INVITATION =
      """
      {"email":"  INVITEE@example.com  ","tenantRole":"HQ_ADMIN"}
      """;

  @Autowired private MockMvc mvc;
  @Autowired private JwtTokenProvider jwt;
  @Autowired private TenantRepository tenants;
  @Autowired private TenantMembershipRepository memberships;
  @Autowired private BranchRepository branches;
  @Autowired private BranchMembershipRepository assignments;
  @Autowired private InvitationRepository invitations;
  @Autowired private InvitationService invitationService;
  @Autowired private UserRepository users;

  private Tenant tenant;
  private User admin;

  @BeforeEach
  void setUp() {
    tenant = tenants.save(Tenant.create("A会社"));
    admin = createUser("admin@example.com");
    join(tenant, admin, TenantRole.HQ_ADMIN);
  }

  @Test
  void issuesListsAndRevokesWithoutLeakingTokenOutsideIssueResponse() throws Exception {
    String issued =
        mvc.perform(issue(admin, HQ_INVITATION).with(csrf().asHeader()))
            .andExpect(status().isCreated())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.tokenHash").doesNotHaveJsonPath())
            .andReturn()
            .getResponse()
            .getContentAsString();
    var result = JsonMapper.builder().build().readTree(issued);
    String id = result.get("id").asString();
    String url = result.get("inviteUrl").asString();
    assertThat(url).matches("/invite#token=[A-Za-z0-9_-]{43}");
    String rawToken = url.substring("/invite#token=".length());
    String hash = invitations.findById(Long.valueOf(id)).orElseThrow().getTokenHash();

    String list =
        mvc.perform(
                auth(get("/api/invitations"), admin).param("status", "PENDING").param("size", "1"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.items[0].id").value(id))
            .andExpect(jsonPath("$.items[0].email").value("invitee@example.com"))
            .andExpect(jsonPath("$.items[0].expired").value(false))
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.items[0].inviteUrl").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.items[0].tokenHash").doesNotHaveJsonPath())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(list).doesNotContain(rawToken, hash);

    String revoked =
        mvc.perform(auth(post("/api/invitations/{id}/revoke", id), admin).with(csrf().asHeader()))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.id").value(id))
            .andExpect(jsonPath("$.email").value("invitee@example.com"))
            .andExpect(jsonPath("$.status").value("REVOKED"))
            .andExpect(jsonPath("$.expiresAt").exists())
            .andExpect(jsonPath("$.inviteUrl").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.tokenHash").doesNotHaveJsonPath())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(revoked).doesNotContain(rawToken, hash);
    assertThat(invitations.findById(Long.valueOf(id)).orElseThrow().getStatus())
        .isEqualTo(InvitationStatus.REVOKED);

    mvc.perform(auth(post("/api/invitations/{id}/revoke", id), admin).with(csrf().asHeader()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ORG_STATE_CONFLICT"));
  }

  @Test
  void rejectsDuplicateAndInvalidInvitationInput() throws Exception {
    mvc.perform(issue(admin, HQ_INVITATION).with(csrf().asHeader()))
        .andExpect(status().isCreated());
    mvc.perform(issue(admin, HQ_INVITATION).with(csrf().asHeader()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ORG_INVITATION_CONFLICT"));
    mvc.perform(
            issue(
                    admin,
                    """
            {"email":"staff@example.com","tenantRole":"MEMBER"}
            """)
                .with(csrf().asHeader()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"));
  }

  @Test
  void limitsManagerToOwnBranchAndRejectsEscalation() throws Exception {
    Branch managed = branches.save(Branch.create(tenant.getId(), "新宿店", null));
    Branch other = branches.save(Branch.create(tenant.getId(), "渋谷店", null));
    User manager = createUser("manager@example.com");
    TenantMembership member = join(tenant, manager, TenantRole.MEMBER);
    assignments.save(
        BranchMembership.assign(
            tenant.getId(), managed.getId(), member.getId(), BranchRole.MANAGER, JOINED_AT));
    InvitationResponse own =
        invitationService.issue(
            admin.getId(),
            tenant.getId(),
            "own@example.com",
            TenantRole.MEMBER,
            managed.getId(),
            BranchRole.STAFF);
    invitationService.issue(
        admin.getId(),
        tenant.getId(),
        "other@example.com",
        TenantRole.MEMBER,
        other.getId(),
        BranchRole.STAFF);

    mvc.perform(auth(get("/api/invitations"), manager))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(1))
        .andExpect(jsonPath("$.items[0].id").value(own.id()));
    mvc.perform(auth(get("/api/invitations"), manager).param("branchId", other.getId().toString()))
        .andExpect(status().isForbidden());
    mvc.perform(
            issue(
                    manager,
                    """
            {"email":"new@example.com","tenantRole":"MEMBER","branchId":"%s","branchRole":"MANAGER"}
            """
                        .formatted(managed.getId()))
                .with(csrf().asHeader()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_FORBIDDEN"));
  }

  @Test
  void requiresTenantScopeAndCsrfAndHidesCrossTenantInvitations() throws Exception {
    Tenant other = tenants.save(Tenant.create("B会社"));
    join(other, admin, TenantRole.HQ_ADMIN);
    InvitationResponse foreign =
        invitationService.issue(
            admin.getId(), other.getId(), "foreign@example.com", TenantRole.HQ_ADMIN, null, null);

    mvc.perform(get("/api/invitations")).andExpect(status().isUnauthorized());
    mvc.perform(
            get("/api/invitations")
                .header(HttpHeaders.AUTHORIZATION, bearer(admin, TenantContext.account())))
        .andExpect(status().isForbidden());
    mvc.perform(issue(admin, HQ_INVITATION)).andExpect(status().isForbidden());
    mvc.perform(auth(post("/api/invitations/{id}/revoke", foreign.id()), admin))
        .andExpect(status().isForbidden());
    mvc.perform(
            auth(post("/api/invitations/{id}/revoke", foreign.id()), admin).with(csrf().asHeader()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
    mvc.perform(auth(get("/api/invitations"), admin).param("tenantId", other.getId().toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalElements").value(0));
  }

  private MockHttpServletRequestBuilder issue(User user, String body) {
    return auth(post("/api/invitations"), user)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, User user) {
    return request.header(
        HttpHeaders.AUTHORIZATION, bearer(user, TenantContext.tenant(tenant.getId())));
  }

  private String bearer(User user, TenantContext context) {
    return "Bearer "
        + jwt.issueAccessToken(user.getId(), new AccessTokenContext(context, UUID.randomUUID()))
            .tokenValue();
  }

  private User createUser(String email) {
    return users.save(User.createVerified(email, "社員", JOINED_AT));
  }

  private TenantMembership join(Tenant company, User user, TenantRole role) {
    return memberships.save(TenantMembership.join(company.getId(), user.getId(), role, JOINED_AT));
  }
}
