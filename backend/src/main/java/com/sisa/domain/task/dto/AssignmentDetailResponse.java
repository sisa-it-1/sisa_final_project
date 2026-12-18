package com.sisa.domain.task.dto;

import com.sisa.domain.task.entity.TaskAssignmentStatus;
import java.time.LocalDateTime;

public record AssignmentDetailResponse(
    Long id,
    Long taskId,
    Long branchId,
    Long assigneeMembershipId,
    String title,
    String content,
    LocalDateTime dueAt,
    TaskAssignmentStatus status,
    boolean overdue,
    boolean canSubmit,
    Long version) {}
