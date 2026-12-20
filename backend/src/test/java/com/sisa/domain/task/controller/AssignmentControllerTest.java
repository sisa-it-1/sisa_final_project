package com.sisa.domain.task.controller;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.jwt.AccessTokenContext;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.task.dto.AssigneeUpdateResponse;
import com.sisa.domain.task.dto.AssignmentDetailResponse;
import com.sisa.domain.task.dto.AssignmentListResponse;
import com.sisa.domain.task.dto.AssignmentSummaryResponse;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.domain.task.service.AssignmentService;
import com.sisa.domain.task.service.TaskRole;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.GlobalExceptionHandler;
import com.sisa.global.security.AuthRateLimitFilter;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.BearerTokenResolver;
import com.sisa.global.security.ClientIpResolver;
import com.sisa.global.security.CustomAccessDeniedHandler;
import com.sisa.global.security.CustomAuthenticationEntryPoint;
import com.sisa.global.security.SecurityConfig;
import com.sisa.global.security.SecurityErrorResponseWriter;
import com.sisa.global.security.TenantContext;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AssignmentController.class)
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
  BearerTokenResolver.class,
  AssignmentActorResolver.class
})
class AssignmentControllerTest {

  private static final String URL = "/api/tenants/10/assignments";
  private static final String TOKEN = "exampleHeader.examplePayload.exampleSignature";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private AssignmentService assignmentService;

  @MockitoBean private MembershipAccess membershipAccess;

  @MockitoBean private TenantMembershipRepository tenantMembershipRepository;

  @MockitoBean private BranchMembershipRepository branchMembershipRepository;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  private AuthenticatedUser principal() {
    return new AuthenticatedUser(1L, "user@example.com", "test-user", UserStatus.ACTIVE);
  }

  private AssignmentActor actor() {
    return new AssignmentActor(1L, 10L, 1L, TaskRole.HQ_ADMIN, Set.of(), Set.of());
  }

  private void authenticate() {
    authenticate(TenantContext.tenant(10L));
    TenantMembership membership = mock(TenantMembership.class);
    given(membership.getRole()).willReturn(TenantRole.HQ_ADMIN);
    given(membership.getId()).willReturn(1L);
    given(tenantMembershipRepository.findByTenantIdAndUserId(10L, 1L))
        .willReturn(Optional.of(membership));
  }

  private void authenticate(TenantContext context) {
    given(jwtTokenProvider.verifyAccessToken(TOKEN))
        .willReturn(
            new VerifiedAccessToken(
                1L,
                "test-token-id",
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:15:00Z"),
                new AccessTokenContext(context, UUID.randomUUID())));

    given(authenticatedUserService.load(1L)).willReturn(principal());
  }

  @Test
  void rejectsUnauthenticatedRequest() throws Exception {
    mockMvc
        .perform(get(URL))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));

    verifyNoInteractions(tenantMembershipRepository, membershipAccess, assignmentService);
  }

  @Test
  void rejectsAccountScope() throws Exception {
    authenticate(TenantContext.account());

    mockMvc
        .perform(get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
        .andExpect(status().isForbidden());

    verifyNoInteractions(tenantMembershipRepository, membershipAccess, assignmentService);
  }

  @Test
  void rejectsPathOutsideSelectedTenant() throws Exception {
    authenticate(TenantContext.tenant(20L));

    mockMvc
        .perform(get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    verifyNoInteractions(tenantMembershipRepository, membershipAccess, assignmentService);
  }

  @Test
  void returnsAssignmentListForAuthenticatedUser() throws Exception {
    authenticate();

    AssignmentActor actor = actor();

    AssignmentSummaryResponse summary =
        new AssignmentSummaryResponse(
            301L,
            300L,
            101L,
            "테스트 업무",
            TaskAssignmentStatus.ASSIGNED,
            LocalDateTime.now().plusDays(1),
            false);

    AssignmentListResponse response = new AssignmentListResponse(List.of(summary), 0, 20, 1, 1);

    given(assignmentService.getList(actor, 101L, null, null, 0, 20)).willReturn(response);

    mockMvc
        .perform(
            get(URL).param("branchId", "101").header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.items[0].id").value(301))
        .andExpect(jsonPath("$.items[0].taskId").value(300))
        .andExpect(jsonPath("$.items[0].branchId").value(101))
        .andExpect(jsonPath("$.items[0].title").value("테스트 업무"))
        .andExpect(jsonPath("$.items[0].status").value("ASSIGNED"))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20))
        .andExpect(jsonPath("$.totalElements").value(1));

    verify(membershipAccess).requireTenant(1L, 10L);
    verify(assignmentService).getList(actor, 101L, null, null, 0, 20);
  }

  @Test
  void returnsAssignmentDetailForAuthenticatedUser() throws Exception {
    authenticate();

    AssignmentActor actor = actor();

    AssignmentDetailResponse response =
        new AssignmentDetailResponse(
            301L,
            300L,
            101L,
            2L,
            "테스트 업무",
            "업무 내용",
            LocalDateTime.now().plusDays(1),
            TaskAssignmentStatus.ASSIGNED,
            false,
            false,
            0L,
            3L);

    given(assignmentService.getDetail(actor, 301L)).willReturn(response);

    mockMvc
        .perform(get(URL + "/301").header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.id").value(301))
        .andExpect(jsonPath("$.taskId").value(300))
        .andExpect(jsonPath("$.title").value("테스트 업무"))
        .andExpect(jsonPath("$.content").value("업무 내용"))
        .andExpect(jsonPath("$.status").value("ASSIGNED"))
        .andExpect(jsonPath("$.canSubmit").value(false))
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.taskVersion").value(3));

    verify(membershipAccess).requireTenant(1L, 10L);
    verify(assignmentService).getDetail(actor, 301L);
  }

  @Test
  void changesAssignmentAssigneeForAuthenticatedUser() throws Exception {
    authenticate();

    AssignmentActor actor = actor();

    AssigneeUpdateResponse response =
        new AssigneeUpdateResponse(301L, 300L, 101L, 2L, TaskAssignmentStatus.ASSIGNED, 1L);

    given(
            assignmentService.changeAssignee(
                org.mockito.ArgumentMatchers.eq(actor),
                org.mockito.ArgumentMatchers.eq(301L),
                org.mockito.ArgumentMatchers.any()))
        .willReturn(response);

    mockMvc
        .perform(
            patch(URL + "/301/assignee")
                .with(csrf())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "assigneeMembershipId": "2",
                      "version": 0
                    }
                    """))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.id").value(301))
        .andExpect(jsonPath("$.taskId").value(300))
        .andExpect(jsonPath("$.branchId").value(101))
        .andExpect(jsonPath("$.assigneeMembershipId").value(2))
        .andExpect(jsonPath("$.status").value("ASSIGNED"))
        .andExpect(jsonPath("$.version").value(1));

    verify(membershipAccess).requireTenant(1L, 10L);
    verify(assignmentService)
        .changeAssignee(
            org.mockito.ArgumentMatchers.eq(actor),
            org.mockito.ArgumentMatchers.eq(301L),
            org.mockito.ArgumentMatchers.any());
  }
}
