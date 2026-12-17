package com.sisa.domain.organization.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.domain.organization.dto.TenantMembershipResponse;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.service.TenantMembershipService;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = OrganizationController.class)
@ActiveProfiles("test")
@Import({
  SecurityConfig.class,
  SecurityErrorResponseWriter.class,
  CustomAuthenticationEntryPoint.class,
  CustomAccessDeniedHandler.class,
  GlobalExceptionHandler.class,
  AuthRateLimitConfig.class,
  AuthRateLimitFilter.class,
  ClientIpResolver.class,
  BearerTokenResolver.class
})
class OrganizationControllerTest {

  private static final String URL = "/api/organizations/me/memberships";
  private static final String TOKEN = "exampleHeader.examplePayload.exampleSignature";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private TenantMembershipService tenantMembershipService;
  @MockitoBean private AuthenticatedUserService authenticatedUserService;
  @MockitoBean private JwtTokenProvider jwtTokenProvider;
  @MockitoBean private AuthRateLimitService authRateLimitService;

  @Test
  void rejectsUnauthenticatedRequest() throws Exception {
    mockMvc
        .perform(get(URL))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));

    verifyNoInteractions(tenantMembershipService);
  }

  @Test
  void returnsMyMembershipsForAuthenticatedUser() throws Exception {
    AuthenticatedUser principal =
        new AuthenticatedUser(
            1L, "user@example.com", "test-user", UserStatus.ACTIVE, TenantContext.tenant(10L));

    when(jwtTokenProvider.verifyAccessToken(TOKEN))
        .thenReturn(
            new VerifiedAccessToken(
                1L,
                "test-token-id",
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:15:00Z"),
                new AccessTokenContext(principal.tenantContext(), UUID.randomUUID())));

    when(authenticatedUserService.load(1L)).thenReturn(principal);

    when(tenantMembershipService.getMyMemberships(principal))
        .thenReturn(List.of(new TenantMembershipResponse(10L, "테스트 회사", TenantRole.HQ_ADMIN)));

    mockMvc
        .perform(get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$[0].tenantId").value(10))
        .andExpect(jsonPath("$[0].tenantName").value("테스트 회사"))
        .andExpect(jsonPath("$[0].role").value("HQ_ADMIN"));

    verify(tenantMembershipService).getMyMemberships(principal);
  }
}
