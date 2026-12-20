package com.sisa.domain.task.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.sisa.domain.task.dto.AssignmentTranslationResponse;
import com.sisa.domain.task.dto.TaskTranslationResponse;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.domain.task.service.TaskActor;
import com.sisa.domain.task.service.TaskActorResolver;
import com.sisa.domain.task.service.TaskRole;
import com.sisa.domain.task.service.TaskTranslationService;
import com.sisa.domain.translation.error.TranslationErrorCode;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 업무 지시 번역 API의 요청·응답 계약과 Actor 확인 테스트 (TRN-API-04, TRN-API-05). */
@WebMvcTest(controllers = TaskTranslationController.class)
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
  TaskActorResolver.class,
  AssignmentActorResolver.class
})
class TaskTranslationControllerTest {

  private static final String TASK_URL = "/api/tenants/10/tasks/300/translations";
  private static final String ASSIGNMENT_URL = "/api/tenants/10/assignments/301/translations";
  private static final String TOKEN = "exampleHeader.examplePayload.exampleSignature";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private TaskTranslationService taskTranslationService;

  @MockitoBean private MembershipAccess membershipAccess;

  @MockitoBean private TenantMembershipRepository tenantMembershipRepository;

  @MockitoBean private BranchMembershipRepository branchMembershipRepository;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  private void authenticate(TenantContext context, TenantRole role) {
    given(jwtTokenProvider.verifyAccessToken(TOKEN))
        .willReturn(
            new VerifiedAccessToken(
                1L,
                "test-token-id",
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:15:00Z"),
                new AccessTokenContext(context, UUID.randomUUID())));
    given(authenticatedUserService.load(1L))
        .willReturn(new AuthenticatedUser(1L, "user@example.com", "test-user", UserStatus.ACTIVE));

    TenantMembership membership = mock(TenantMembership.class);
    given(membership.getRole()).willReturn(role);
    given(membership.getId()).willReturn(1L);
    given(tenantMembershipRepository.findByTenantIdAndUserId(10L, 1L))
        .willReturn(Optional.of(membership));
  }

  private MockHttpServletRequestBuilder translate(String url, String body) {
    return post(url)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN)
        .with(csrf())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  @Test
  @DisplayName("본사 관리자는 업무 지시 번역을 받고 응답은 저장되지 않는다(no-store)")
  void translatesTaskForHqAdmin() throws Exception {
    authenticate(TenantContext.tenant(10L), TenantRole.HQ_ADMIN);
    TaskActor actor = new TaskActor(1L, 10L, TaskRole.HQ_ADMIN);
    given(taskTranslationService.translateTask(actor, 300L, "ko"))
        .willReturn(new TaskTranslationResponse(300L, 2L, "ko", "[ko] 清掃", null));

    mockMvc
        .perform(translate(TASK_URL, "{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.taskId").value(300))
        .andExpect(jsonPath("$.sourceVersion").value(2))
        .andExpect(jsonPath("$.targetLanguage").value("ko"))
        .andExpect(jsonPath("$.translatedTitle").value("[ko] 清掃"))
        .andExpect(jsonPath("$.translatedContent").doesNotExist());

    verify(membershipAccess).requireTenant(1L, 10L);
    verify(taskTranslationService).translateTask(actor, 300L, "ko");
  }

  @Test
  @DisplayName("배정 업무 번역은 assignmentId와 업무 버전을 함께 반환한다")
  void translatesAssignment() throws Exception {
    authenticate(TenantContext.tenant(10L), TenantRole.HQ_ADMIN);
    AssignmentActor actor =
        new AssignmentActor(1L, 10L, 1L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());
    given(taskTranslationService.translateAssignment(actor, 301L, "ja"))
        .willReturn(new AssignmentTranslationResponse(301L, 300L, 4L, "ja", "[ja] 청소", "[ja] 내용"));

    mockMvc
        .perform(translate(ASSIGNMENT_URL, "{\"targetLanguage\":\"ja\"}"))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.assignmentId").value(301))
        .andExpect(jsonPath("$.taskId").value(300))
        .andExpect(jsonPath("$.sourceVersion").value(4))
        .andExpect(jsonPath("$.translatedTitle").value("[ja] 청소"))
        .andExpect(jsonPath("$.translatedContent").value("[ja] 내용"));
  }

  @Test
  @DisplayName("본사 관리자가 아닌 사용자는 업무 번역 API에 접근할 수 없다")
  void rejectsTaskTranslationForNonHqMember() throws Exception {
    authenticate(TenantContext.tenant(10L), TenantRole.MEMBER);

    mockMvc
        .perform(translate(TASK_URL, "{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    verifyNoInteractions(taskTranslationService);
  }

  @Test
  @DisplayName("선택한 회사와 URL의 회사가 다르면 두 API 모두 거부한다")
  void rejectsPathOutsideSelectedTenant() throws Exception {
    authenticate(TenantContext.tenant(20L), TenantRole.HQ_ADMIN);

    mockMvc
        .perform(translate(TASK_URL, "{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));
    mockMvc
        .perform(translate(ASSIGNMENT_URL, "{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("TASK_ACCESS_DENIED"));

    verifyNoInteractions(taskTranslationService, membershipAccess);
  }

  @Test
  @DisplayName("CSRF 토큰이 없으면 번역하지 않는다")
  void rejectsRequestWithoutCsrf() throws Exception {
    authenticate(TenantContext.tenant(10L), TenantRole.HQ_ADMIN);

    mockMvc
        .perform(
            post(ASSIGNMENT_URL)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetLanguage\":\"ko\"}"))
        .andExpect(status().isForbidden());

    verifyNoInteractions(taskTranslationService);
  }

  @Test
  @DisplayName("언어가 비어 있거나 Body가 잘못되면 400이고 번역하지 않는다")
  void rejectsInvalidBody() throws Exception {
    authenticate(TenantContext.tenant(10L), TenantRole.HQ_ADMIN);

    mockMvc
        .perform(translate(TASK_URL, "{\"targetLanguage\":\" \"}"))
        .andExpect(status().isBadRequest());
    mockMvc.perform(translate(ASSIGNMENT_URL, "{")).andExpect(status().isBadRequest());

    verifyNoInteractions(taskTranslationService);
  }

  @Test
  @DisplayName("Service의 오류 코드와 HTTP 상태를 그대로 반환한다")
  void mapsServiceErrors() throws Exception {
    authenticate(TenantContext.tenant(10L), TenantRole.HQ_ADMIN);

    given(taskTranslationService.translateAssignment(any(), any(), any()))
        .willThrow(new BusinessException(TaskErrorCode.TASK_NOT_FOUND))
        .willThrow(new BusinessException(TranslationErrorCode.LANGUAGE_UNSUPPORTED))
        .willThrow(new BusinessException(TranslationErrorCode.RATE_LIMITED))
        .willThrow(new BusinessException(TranslationErrorCode.RATE_LIMIT_UNAVAILABLE))
        .willThrow(new BusinessException(TranslationErrorCode.PROVIDER_UNAVAILABLE));

    String body = "{\"targetLanguage\":\"ko\"}";
    mockMvc
        .perform(translate(ASSIGNMENT_URL, body))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));
    mockMvc
        .perform(translate(ASSIGNMENT_URL, body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TRN_LANGUAGE_UNSUPPORTED"));
    mockMvc
        .perform(translate(ASSIGNMENT_URL, body))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("TRN_RATE_LIMITED"));
    mockMvc
        .perform(translate(ASSIGNMENT_URL, body))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("TRN_RATE_LIMIT_UNAVAILABLE"));
    mockMvc
        .perform(translate(ASSIGNMENT_URL, body))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("TRN_PROVIDER_UNAVAILABLE"));
  }
}
