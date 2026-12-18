package com.sisa.domain.organization.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import com.sisa.domain.organization.entity.MembershipStatus;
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
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class O08ControllerIntegrationTest {
  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 15, 9, 0);

  @Autowired private MockMvc mvc;
  @Autowired private JwtTokenProvider jwt;
  @Autowired private TenantRepository tenants;
  @Autowired private BranchRepository branches;
  @Autowired private UserRepository users;
  @Autowired private TenantMembershipRepository memberships;
  @Autowired private BranchMembershipRepository assignments;
  @Autowired private InvitationRepository invitations;
  @Autowired private InvitationService invitationService;
  @Autowired private EntityManager entityManager;

  private Tenant tenant;
  private Branch branch;
  private User admin;
  private TenantMembership adminMembership;

  @BeforeEach
  void setUp() {
    tenant = tenants.save(Tenant.create("A会社"));
    branch = branches.save(Branch.create(tenant.getId(), "新宿店", null));
    admin = user("admin@example.com");
    adminMembership = join(tenant, admin, TenantRole.HQ_ADMIN);
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void acceptsIntoInvitingCompanyInEitherScope(boolean tenantScope) throws Exception {
    User invitee = user("invitee@example.com");
    TenantContext context = TenantContext.account();
    if (tenantScope) {
      Tenant other = tenants.save(Tenant.create("B会社"));
      join(other, invitee, TenantRole.MEMBER);
      context = TenantContext.tenant(other.getId());
    }
    InvitationResponse issued = issue(invitee);
    String body = tokenBody(issued);

    mvc.perform(
            authorized(post("/api/invitations/accept"), invitee, context, body)
                .with(csrf().asHeader()))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        .andExpect(jsonPath("$.tenantId").value(tenant.getId().toString()))
        .andExpect(jsonPath("$.branchId").value(branch.getId().toString()))
        .andExpect(jsonPath("$.membershipId").isString())
        .andExpect(jsonPath("$.status").value("ACCEPTED"))
        .andExpect(jsonPath("$.accessToken").doesNotHaveJsonPath());
    entityManager.flush();
    entityManager.clear();
    TenantMembership accepted =
        memberships.findByTenantIdAndUserId(tenant.getId(), invitee.getId()).orElseThrow();
    assertThat(
            assignments
                .findByTenantIdAndBranchIdAndTenantMembershipId(
                    tenant.getId(), branch.getId(), accepted.getId())
                .orElseThrow()
                .getRole())
        .isEqualTo(BranchRole.STAFF);
    assertThat(invitations.findById(Long.valueOf(issued.id())).orElseThrow().getAcceptedBy())
        .isEqualTo(invitee.getId());

    mvc.perform(
            authorized(post("/api/invitations/accept"), invitee, context, body)
                .with(csrf().asHeader()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("ORG_INVITATION_INVALID"));
  }

  @Test
  void rejectsWrongEmailMissingCsrfAndAnonymousAcceptance() throws Exception {
    User invitee = user("invitee@example.com");
    User other = user("other@example.com");
    InvitationResponse issued = issue(invitee);
    String body = tokenBody(issued);
    mvc.perform(
            post("/api/invitations/accept")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .with(csrf().asHeader()))
        .andExpect(status().isUnauthorized());
    mvc.perform(authorized(post("/api/invitations/accept"), invitee, TenantContext.account(), body))
        .andExpect(status().isForbidden());
    mvc.perform(
            authorized(post("/api/invitations/accept"), other, TenantContext.account(), body)
                .with(csrf().asHeader()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_INVITATION_FORBIDDEN"));
    assertThat(invitations.findById(Long.valueOf(issued.id())).orElseThrow().getStatus())
        .isEqualTo(InvitationStatus.PENDING);
  }

  @Test
  void deactivatesCompanyAndBranchMembershipAndPreservesOtherCompany() throws Exception {
    User staff = user("staff@example.com");
    TenantMembership member = join(tenant, staff, TenantRole.MEMBER);
    BranchMembership assignment = assign(member, BranchRole.STAFF);
    Tenant other = tenants.save(Tenant.create("B会社"));
    TenantMembership otherMembership = join(other, staff, TenantRole.MEMBER);

    mvc.perform(
            tenantWrite(
                    patch("/api/memberships/{membershipId}", member.getId()),
                    admin,
                    """
            {"status":"INACTIVE"}
            """)
                .param("tenantId", other.getId().toString()))
        .andExpect(status().isNoContent())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    entityManager.flush();
    entityManager.clear();
    assertThat(memberships.findById(member.getId()).orElseThrow().getStatus())
        .isEqualTo(MembershipStatus.INACTIVE);
    assertThat(assignments.findById(assignment.getId()).orElseThrow().getStatus())
        .isEqualTo(MembershipStatus.INACTIVE);
    assertThat(memberships.findById(otherMembership.getId()).orElseThrow().getStatus())
        .isEqualTo(MembershipStatus.ACTIVE);

    mvc.perform(
            tenantWrite(
                patch("/api/memberships/{membershipId}", otherMembership.getId()),
                admin,
                """
            {"status":"INACTIVE"}
            """))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }

  @Test
  void protectsLastAdministratorAndRequiresTenantScopeForChanges() throws Exception {
    String route = "/api/memberships/{membershipId}";
    String body =
        """
        {"role":"MEMBER"}
        """;
    mvc.perform(
            authorized(patch(route, adminMembership.getId()), admin, TenantContext.account(), body)
                .with(csrf().asHeader()))
        .andExpect(status().isForbidden());
    mvc.perform(tenantWrite(patch(route, adminMembership.getId()), admin, "{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_INVALID_REQUEST"));
    mvc.perform(tenantWrite(patch(route, adminMembership.getId()), admin, body))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ORG_MEMBERSHIP_CONFLICT"));
  }

  @Test
  void updatesStaffAssignmentWithoutAllowingManagerPromotion() throws Exception {
    User manager = user("manager@example.com");
    assign(join(tenant, manager, TenantRole.MEMBER), BranchRole.MANAGER);
    TenantMembership staff = join(tenant, user("staff@example.com"), TenantRole.MEMBER);
    String route = "/api/memberships/{membershipId}/branches/{branchId}";
    String active =
        """
        {"role":"STAFF","status":"ACTIVE"}
        """;

    mvc.perform(tenantWrite(put(route, staff.getId(), branch.getId()), manager, active))
        .andExpect(status().isNoContent());
    mvc.perform(tenantWrite(put(route, staff.getId(), branch.getId()), manager, active))
        .andExpect(status().isNoContent());
    BranchMembership assigned =
        assignments
            .findByTenantIdAndBranchIdAndTenantMembershipId(
                tenant.getId(), branch.getId(), staff.getId())
            .orElseThrow();
    assertThat(assigned.getRole()).isEqualTo(BranchRole.STAFF);
    mvc.perform(
            tenantWrite(
                put(route, staff.getId(), branch.getId()),
                manager,
                """
            {"status":"INACTIVE"}
            """))
        .andExpect(status().isNoContent());
    assertThat(assigned.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    mvc.perform(
            tenantWrite(
                put(route, staff.getId(), branch.getId()),
                manager,
                """
            {"role":"MANAGER","status":"ACTIVE"}
            """))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_FORBIDDEN"));
  }

  private User user(String email) {
    return users.save(User.createVerified(email, "社員", JOINED_AT));
  }

  private TenantMembership join(Tenant company, User user, TenantRole role) {
    return memberships.save(TenantMembership.join(company.getId(), user.getId(), role, JOINED_AT));
  }

  private BranchMembership assign(TenantMembership membership, BranchRole role) {
    return assignments.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), role, JOINED_AT));
  }

  private InvitationResponse issue(User invitee) {
    return invitationService.issue(
        admin.getId(),
        tenant.getId(),
        invitee.getEmail(),
        TenantRole.MEMBER,
        branch.getId(),
        BranchRole.STAFF);
  }

  private String tokenBody(InvitationResponse issued) {
    return "{\"token\":\"%s\"}".formatted(issued.inviteUrl().substring("/invite#token=".length()));
  }

  private MockHttpServletRequestBuilder tenantWrite(
      MockHttpServletRequestBuilder request, User user, String body) {
    return authorized(request, user, TenantContext.tenant(tenant.getId()), body)
        .with(csrf().asHeader());
  }

  private MockHttpServletRequestBuilder authorized(
      MockHttpServletRequestBuilder request, User user, TenantContext context, String body) {
    String token =
        jwt.issueAccessToken(user.getId(), new AccessTokenContext(context, UUID.randomUUID()))
            .tokenValue();
    return request
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }
}
