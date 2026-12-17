package com.sisa.domain.task.service;

import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TaskActorResolver {

  private final TenantMembershipRepository tenantMembershipRepository;
  private final MembershipAccess membershipAccess;

  public TaskActor resolve(AuthenticatedUser principal, Long pathTenantId) {
    if (principal == null) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }
    Long tenantId = principal.requireTenantId();
    if (!tenantId.equals(pathTenantId)) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    membershipAccess.requireTenant(principal.userId(), tenantId);
    tenantMembershipRepository
        .findByTenantIdAndUserId(tenantId, principal.userId())
        .filter(membership -> membership.getRole() == TenantRole.HQ_ADMIN)
        .orElseThrow(() -> new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED));

    return new TaskActor(principal.userId(), tenantId, TaskRole.HQ_ADMIN);
  }
}
