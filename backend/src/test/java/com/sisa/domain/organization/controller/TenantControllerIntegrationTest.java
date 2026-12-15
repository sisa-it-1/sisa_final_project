package com.sisa.domain.organization.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.service.TenantService;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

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

  private User createUser(String email) {
    return userRepository.save(
        User.createVerified(email, "社員", LocalDateTime.of(2026, 12, 15, 9, 0)));
  }

  private String bearerToken(User user) {
    return "Bearer " + jwtTokenProvider.issueAccessToken(user.getId()).tokenValue();
  }
}
