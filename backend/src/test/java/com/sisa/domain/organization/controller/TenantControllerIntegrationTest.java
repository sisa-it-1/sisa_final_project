package com.sisa.domain.organization.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.organization.entity.MembershipStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.service.TenantService;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.security.TenantContext;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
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
class TenantControllerIntegrationTest {
  @Autowired private MockMvc mockMvc;
  @Autowired private JwtTokenProvider jwtTokenProvider;
  @Autowired private UserRepository userRepository;
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private TenantService tenantService;
  @Autowired private EntityManager entityManager;

  @Test
  void listsOnlyTheAuthenticatedUsersTenants() throws Exception {
    User user = createUser("member@example.com");
    User otherUser = createUser("other@example.com");
    Tenant tenant = tenantService.create(user.getId(), "A会社");
    tenantService.create(otherUser.getId(), "B会社");
    TenantMembership membership =
        tenantMembershipRepository
            .findByTenantIdAndUserId(tenant.getId(), user.getId())
            .orElseThrow();

    mockMvc
        .perform(
            get("/api/tenants/me")
                .header(HttpHeaders.AUTHORIZATION, bearerToken(user))
                .param("userId", otherUser.getId().toString()))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].tenantId").value(tenant.getId().toString()))
        .andExpect(jsonPath("$.items[0].name").value("A会社"))
        .andExpect(jsonPath("$.items[0].membershipId").value(membership.getId().toString()))
        .andExpect(jsonPath("$.items[0].role").value("HQ_ADMIN"));
  }

  @Test
  void returnsAnEmptyListForAnAuthenticatedUserWithoutMemberships() throws Exception {
    User user = createUser("unaffiliated@example.com");

    mockMvc
        .perform(get("/api/tenants/me").header(HttpHeaders.AUTHORIZATION, bearerToken(user)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isArray())
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void rejectsUnauthenticatedRequests() throws Exception {
    mockMvc.perform(get("/api/tenants/me")).andExpect(status().isUnauthorized());
  }

  @Test
  void createsTenantAndActiveHqAdminMembershipFromAccountScope() throws Exception {
    User user = createUser("creator@example.com");
    var result =
        mockMvc
            .perform(
                json(post("/api/tenants"), user, TenantContext.account(), "  A会社  ")
                    .with(csrf().asHeader()))
            .andExpect(status().isCreated())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.name").value("A会社"))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andReturn();
    long tenantId =
        JsonMapper.builder()
            .build()
            .readTree(result.getResponse().getContentAsString())
            .get("id")
            .asLong();
    TenantMembership membership =
        tenantMembershipRepository.findByTenantIdAndUserId(tenantId, user.getId()).orElseThrow();
    assertThat(membership.getRole()).isEqualTo(TenantRole.HQ_ADMIN);
    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);

    mockMvc
        .perform(
            json(post("/api/tenants"), user, TenantContext.account(), "B会社")
                .with(csrf().asHeader()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_FORBIDDEN"));
    mockMvc
        .perform(
            json(post("/api/tenants"), user, TenantContext.tenant(tenantId), "B会社")
                .with(csrf().asHeader()))
        .andExpect(status().isForbidden());
  }

  @Test
  void readsAndRenamesOnlyTheTenantInTheAccessToken() throws Exception {
    User admin = createUser("admin@example.com");
    Tenant tenant = tenantService.create(admin.getId(), "A会社");
    User otherAdmin = createUser("other-admin@example.com");
    Tenant other = tenantService.create(otherAdmin.getId(), "B会社");
    TenantContext context = TenantContext.tenant(tenant.getId());

    mockMvc
        .perform(
            get("/api/tenants/current")
                .header(HttpHeaders.AUTHORIZATION, bearerToken(admin, context))
                .param("tenantId", other.getId().toString()))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.id").value(tenant.getId().toString()));
    mockMvc
        .perform(
            json(patch("/api/tenants/current"), admin, context, "新しい会社")
                .param("tenantId", other.getId().toString())
                .with(csrf().asHeader()))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.name").value("新しい会社"));
    assertThat(tenantService.getCurrent(otherAdmin.getId(), other.getId()).name()).isEqualTo("B会社");
    mockMvc
        .perform(
            get("/api/tenants/me").header(HttpHeaders.AUTHORIZATION, bearerToken(admin, context)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].name").value("新しい会社"));
  }

  @Test
  void rejectsAccountScopeAndUnauthorizedMembershipChanges() throws Exception {
    User admin = createUser("admin@example.com");
    Tenant tenant = tenantService.create(admin.getId(), "A会社");
    User member = createUser("member@example.com");
    TenantMembership membership =
        tenantMembershipRepository.save(
            TenantMembership.join(
                tenant.getId(),
                member.getId(),
                TenantRole.MEMBER,
                LocalDateTime.now().minusDays(1)));
    TenantContext context = TenantContext.tenant(tenant.getId());

    mockMvc.perform(get("/api/tenants/current")).andExpect(status().isUnauthorized());
    mockMvc
        .perform(get("/api/tenants/current").header(HttpHeaders.AUTHORIZATION, bearerToken(admin)))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            json(patch("/api/tenants/current"), admin, TenantContext.account(), "別名")
                .with(csrf().asHeader()))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(json(patch("/api/tenants/current"), member, context, "別名").with(csrf().asHeader()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_FORBIDDEN"));
    membership.deactivate(membership.getJoinedAt().plusHours(1));
    tenantMembershipRepository.flush();
    mockMvc
        .perform(
            get("/api/tenants/current")
                .header(HttpHeaders.AUTHORIZATION, bearerToken(member, context)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("ORG_MEMBERSHIP_REQUIRED"));
  }

  @Test
  void rejectsReadingAnInactiveTenant() throws Exception {
    User admin = createUser("admin@example.com");
    Tenant tenant = tenantService.create(admin.getId(), "A会社");
    entityManager.flush();
    entityManager
        .createNativeQuery("UPDATE tenants SET status = 'INACTIVE' WHERE id = :id")
        .setParameter("id", tenant.getId())
        .executeUpdate();
    entityManager.clear();

    mockMvc
        .perform(
            get("/api/tenants/current")
                .header(
                    HttpHeaders.AUTHORIZATION,
                    bearerToken(admin, TenantContext.tenant(tenant.getId()))))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORG_NOT_FOUND"));
  }

  @Test
  void rejectsInvalidNameAndMissingOrInvalidCsrf() throws Exception {
    User user = createUser("creator@example.com");
    TenantContext account = TenantContext.account();
    mockMvc
        .perform(json(post("/api/tenants"), user, account, "  ").with(csrf().asHeader()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("COMMON_VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("name"));
    mockMvc
        .perform(json(post("/api/tenants"), user, account, "A会社"))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            json(post("/api/tenants"), user, account, "A会社")
                .with(csrf().asHeader().useInvalidToken()))
        .andExpect(status().isForbidden());
  }

  private MockHttpServletRequestBuilder json(
      MockHttpServletRequestBuilder request, User user, TenantContext context, String name) {
    return request
        .header(HttpHeaders.AUTHORIZATION, bearerToken(user, context))
        .contentType(MediaType.APPLICATION_JSON)
        .content(JsonMapper.builder().build().writeValueAsString(Map.of("name", name)));
  }

  private User createUser(String email) {
    return userRepository.save(
        User.createVerified(email, "社員", LocalDateTime.of(2026, 12, 15, 9, 0)));
  }

  private String bearerToken(User user) {
    return bearerToken(user, TenantContext.account());
  }

  private String bearerToken(User user, TenantContext tenantContext) {
    AccessTokenContext context = new AccessTokenContext(tenantContext, UUID.randomUUID());
    return "Bearer " + jwtTokenProvider.issueAccessToken(user.getId(), context).tokenValue();
  }
}
