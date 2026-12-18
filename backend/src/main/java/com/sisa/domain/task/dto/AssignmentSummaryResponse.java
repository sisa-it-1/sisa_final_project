package com.sisa.domain.task.dto;

import com.sisa.domain.task.entity.TaskAssignmentStatus;
import java.time.LocalDateTime;

public record AssignmentSummaryResponse(
    Long id,
    Long taskId,
    Long branchId,
    String title,
    TaskAssignmentStatus status,
    LocalDateTime dueAt,
    boolean overdue) {}
