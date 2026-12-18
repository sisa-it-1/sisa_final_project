package com.sisa.domain.report.integration;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.domain.task.service.AssignmentActorResolver;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** 보고 기능에서 현재 인증된 사용자 정보를 조회한다. */
@Component
@RequiredArgsConstructor
public class ReportActorResolver {

  private final AssignmentActorResolver assignmentActorResolver;

  /** 현재 로그인 사용자와 소속 및 역할 정보를 반환한다. */
  public AssignmentActor requireActor() {

    // Spring Security에 저장된 인증 정보를 가져온다.
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

    // 인증되지 않은 사용자의 접근을 거부한다.
    if (authentication == null
        || !authentication.isAuthenticated()
        || !(authentication.getPrincipal() instanceof AuthenticatedUser principal)) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    // 회사에 소속된 TENANT 인증만 허용한다.
    if (principal.scope() != AuthScope.TENANT) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    // 기존 업무 배정 담당자의 인증 및 권한 조회 기능을 재사용한다.
    return assignmentActorResolver.resolve(principal, principal.requireTenantId());
  }
}
