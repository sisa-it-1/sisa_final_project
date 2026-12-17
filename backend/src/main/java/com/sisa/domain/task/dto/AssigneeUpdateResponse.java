package com.sisa.domain.task.dto;

import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;

public record AssigneeUpdateResponse(
    Long id,
    Long taskId,
    Long branchId,
    Long assigneeMembershipId,
    TaskAssignmentStatus status,
    Long version) {

  public static AssigneeUpdateResponse from(TaskAssignment assignment) {
    return new AssigneeUpdateResponse(
        assignment.getId(),
        assignment.getTaskId(),
        assignment.getBranchId(),
        assignment.getTenantMembershipId(),
        assignment.getStatus(),
        assignment.getVersion());
  }
}
