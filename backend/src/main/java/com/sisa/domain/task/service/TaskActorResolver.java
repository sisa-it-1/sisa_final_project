package com.sisa.domain.task.service;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TaskActorResolver {

  private final TenantMembershipRepository tenantMembershipRepository;
  private final TenantRepository tenantRepository;

  public TaskActor resolve(AuthenticatedUser principal, Long tenantId) {

    if (principal == null || tenantId == null || tenantId <= 0) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    boolean activeTenant =
        tenantRepository.findByIdAndStatus(tenantId, OrganizationStatus.ACTIVE).isPresent();

    if (!activeTenant) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    List<TenantMembership> memberships =
        tenantMembershipRepository.findAllByUser_IdAndTenantIdAndStatus(
            principal.userId(), tenantId, OrganizationStatus.ACTIVE);

    if (memberships.size() != 1 || memberships.get(0).getRole() != TenantRole.HQ_ADMIN) {
      throw new BusinessException(TaskErrorCode.TASK_ACCESS_DENIED);
    }

    return new TaskActor(principal.userId(), tenantId, TaskRole.HQ_ADMIN);
  }
}
