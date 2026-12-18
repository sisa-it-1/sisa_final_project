package com.sisa.domain.report.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.domain.task.service.TaskRole;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class ReportActorResolverTest {

  private final AssignmentActorResolver assignmentActorResolver =
      mock(AssignmentActorResolver.class);

  private final ReportActorResolver resolver = new ReportActorResolver(assignmentActorResolver);

  /** 테스트 종료 후 인증 정보를 초기화한다. */
  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  /** 인증되지 않은 사용자의 접근을 거부한다. */
  @Test
  void rejectsUnauthenticatedUser() {

    SecurityContextHolder.clearContext();

    BusinessException exception = assertThrows(BusinessException.class, resolver::requireActor);

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(assignmentActorResolver);
  }

  /** 회사 인증 범위가 아닌 사용자의 접근을 거부한다. */
  @Test
  void rejectsAccountScope() {

    AuthenticatedUser principal =
        new AuthenticatedUser(
            1L, "test@example.com", "Test", UserStatus.ACTIVE, TenantContext.account());

    authenticate(principal);

    BusinessException exception = assertThrows(BusinessException.class, resolver::requireActor);

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(assignmentActorResolver);
  }

  /** 올바르지 않은 인증 객체의 접근을 거부한다. */
  @Test
  void rejectsInvalidPrincipal() {

    authenticate("anonymous");

    assertThrows(BusinessException.class, resolver::requireActor);

    verifyNoInteractions(assignmentActorResolver);
  }

  /** 정상적인 회사 인증 사용자의 정보를 반환한다. */
  @Test
  void resolvesTenantActor() {

    AuthenticatedUser principal =
        new AuthenticatedUser(
            1L, "test@example.com", "Test", UserStatus.ACTIVE, TenantContext.tenant(10L));

    AssignmentActor expected =
        new AssignmentActor(1L, 10L, 100L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

    authenticate(principal);

    when(assignmentActorResolver.resolve(principal, 10L)).thenReturn(expected);

    assertSame(expected, resolver.requireActor());

    verify(assignmentActorResolver).resolve(principal, 10L);
  }

  /** 테스트용 인증 객체를 설정한다. */
  private void authenticate(Object principal) {

    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
  }

  @Test
  void rejectsUnauthenticatedTypedPrincipal() {

    AuthenticatedUser principal =
        new AuthenticatedUser(
            1L, "test@example.com", "Test", UserStatus.ACTIVE, TenantContext.tenant(10L));

    SecurityContextHolder.getContext()
        .setAuthentication(UsernamePasswordAuthenticationToken.unauthenticated(principal, null));

    BusinessException exception = assertThrows(BusinessException.class, resolver::requireActor);

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verifyNoInteractions(assignmentActorResolver);
  }
}
