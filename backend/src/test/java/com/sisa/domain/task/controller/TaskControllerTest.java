package com.sisa.domain.task.controller;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sisa.domain.auth.config.AuthRateLimitConfig;
import com.sisa.domain.auth.jwt.JwtTokenProvider;
import com.sisa.domain.auth.jwt.VerifiedAccessToken;
import com.sisa.domain.auth.service.AuthRateLimitService;
import com.sisa.domain.auth.service.AuthenticatedUserService;
import com.sisa.domain.task.dto.TaskCreateRequest;
import com.sisa.domain.task.dto.TaskResponse;
import com.sisa.domain.task.dto.TaskSummary;
import com.sisa.domain.task.dto.TaskUpdateRequest;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.service.TaskActor;
import com.sisa.domain.task.service.TaskActorResolver;
import com.sisa.domain.task.service.TaskPublishService;
import com.sisa.domain.task.service.TaskRole;
import com.sisa.domain.task.service.TaskService;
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
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = TaskController.class)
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
class TaskControllerTest {

  private static final String URL = "/api/tenants/10/tasks";
  private static final String TOKEN = "exampleHeader.examplePayload.exampleSignature";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private TaskService taskService;

  @MockitoBean private TaskActorResolver taskActorResolver;

  @MockitoBean private AuthenticatedUserService authenticatedUserService;

  @MockitoBean private JwtTokenProvider jwtTokenProvider;

  @MockitoBean private AuthRateLimitService authRateLimitService;

  @MockitoBean private TaskPublishService taskPublishService;

  private AuthenticatedUser principal() {
    return new AuthenticatedUser(1L, "user@example.com", "test-user", UserStatus.ACTIVE);
  }

  private void authenticate() throws Exception {
    given(jwtTokenProvider.verifyAccessToken(TOKEN))
        .willReturn(
            new VerifiedAccessToken(
                1L,
                "test-token-id",
                Instant.parse("2026-12-13T10:00:00Z"),
                Instant.parse("2026-12-13T10:15:00Z")));

    given(authenticatedUserService.load(1L)).willReturn(principal());
  }

  @Test
  void rejectsUnauthenticatedRequest() throws Exception {
    mockMvc
        .perform(get(URL))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));

    verifyNoInteractions(taskActorResolver, taskService);
  }

  @Test
  void returnsTaskListForAuthenticatedHqAdmin() throws Exception {
    authenticate();

    TaskActor actor = new TaskActor(1L, 10L, TaskRole.HQ_ADMIN);

    TaskResponse response =
        new TaskResponse(
            100L, "테스트 업무", "업무 내용", LocalDateTime.now().plusDays(1), TaskStatus.DRAFT, 0L);

    given(taskActorResolver.resolve(principal(), 10L)).willReturn(actor);

    given(
            taskService.getList(
                ArgumentMatchers.eq(actor),
                ArgumentMatchers.<TaskStatus>isNull(),
                ArgumentMatchers.any(Pageable.class)))
        .willReturn(
            new PageImpl<>(
                List.of(
                    new TaskSummary(
                        100L, "테스트 업무", LocalDateTime.now().plusDays(1), TaskStatus.DRAFT, 0L))));

    mockMvc
        .perform(get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.content[0].id").value(100))
        .andExpect(jsonPath("$.content[0].title").value("테스트 업무"))
        .andExpect(jsonPath("$.content[0].status").value("DRAFT"));

    verify(taskService)
        .getList(
            ArgumentMatchers.eq(actor),
            ArgumentMatchers.<TaskStatus>isNull(),
            ArgumentMatchers.any(Pageable.class));
  }

  @Test
  void createsTaskForAuthenticatedHqAdmin() throws Exception {
    authenticate();

    TaskActor actor = new TaskActor(1L, 10L, TaskRole.HQ_ADMIN);

    TaskResponse response =
        new TaskResponse(
            100L, "테스트 업무", "업무 내용", LocalDateTime.now().plusDays(1), TaskStatus.DRAFT, 0L);

    given(taskActorResolver.resolve(principal(), 10L)).willReturn(actor);
    given(
            taskService.create(
                org.mockito.ArgumentMatchers.eq(actor),
                org.mockito.ArgumentMatchers.any(TaskCreateRequest.class)))
        .willReturn(response);

    mockMvc
        .perform(
            post(URL)
                .with(csrf())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "title": "테스트 업무",
                      "content": "업무 내용",
                      "dueAt": "2027-12-31T23:59:00"
                    }
                    """))
        .andExpect(status().isCreated())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.id").value(100))
        .andExpect(jsonPath("$.title").value("테스트 업무"))
        .andExpect(jsonPath("$.status").value("DRAFT"));

    verify(taskActorResolver).resolve(principal(), 10L);
    verify(taskService)
        .create(
            org.mockito.ArgumentMatchers.eq(actor),
            org.mockito.ArgumentMatchers.any(TaskCreateRequest.class));
  }

  @Test
  void returnsTaskDetailForAuthenticatedHqAdmin() throws Exception {
    authenticate();

    TaskActor actor = new TaskActor(1L, 10L, TaskRole.HQ_ADMIN);

    TaskResponse response =
        new TaskResponse(
            100L, "테스트 업무", "업무 내용", LocalDateTime.now().plusDays(1), TaskStatus.DRAFT, 0L);

    given(taskActorResolver.resolve(principal(), 10L)).willReturn(actor);
    given(taskService.getDetail(actor, 100L)).willReturn(response);

    mockMvc
        .perform(get(URL + "/100").header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.id").value(100))
        .andExpect(jsonPath("$.title").value("테스트 업무"))
        .andExpect(jsonPath("$.status").value("DRAFT"));

    verify(taskActorResolver).resolve(principal(), 10L);
    verify(taskService).getDetail(actor, 100L);
  }

  @Test
  void updatesDraftForAuthenticatedHqAdmin() throws Exception {
    authenticate();

    TaskActor actor = new TaskActor(1L, 10L, TaskRole.HQ_ADMIN);

    TaskResponse response =
        new TaskResponse(
            100L, "수정된 업무", "수정된 내용", LocalDateTime.now().plusDays(2), TaskStatus.DRAFT, 1L);

    given(taskActorResolver.resolve(principal(), 10L)).willReturn(actor);
    given(
            taskService.updateDraft(
                org.mockito.ArgumentMatchers.eq(actor),
                org.mockito.ArgumentMatchers.eq(100L),
                org.mockito.ArgumentMatchers.any(TaskUpdateRequest.class)))
        .willReturn(response);

    mockMvc
        .perform(
            patch(URL + "/100")
                .with(csrf())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                  {
                    "version": 0,
                    "title": "수정된 업무",
                    "content": "수정된 내용",
                    "dueAt": "2027-12-31T23:59:00"
                  }
                  """))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        .andExpect(jsonPath("$.id").value(100))
        .andExpect(jsonPath("$.title").value("수정된 업무"))
        .andExpect(jsonPath("$.version").value(1));

    verify(taskActorResolver).resolve(principal(), 10L);
    verify(taskService)
        .updateDraft(
            org.mockito.ArgumentMatchers.eq(actor),
            org.mockito.ArgumentMatchers.eq(100L),
            org.mockito.ArgumentMatchers.any(TaskUpdateRequest.class));
  }
}
