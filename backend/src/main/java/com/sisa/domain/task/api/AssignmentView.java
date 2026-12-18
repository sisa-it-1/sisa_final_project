package com.sisa.domain.task.api;

import com.sisa.domain.task.entity.TaskAssignmentStatus;

public record AssignmentView(
    Long assignmentId,
    Long tenantId,
    Long branchId,
    Long assigneeMembershipId,
    TaskAssignmentStatus status,
    Long version,
    boolean canSubmit,
    boolean canReview) {}
