package com.sisa.domain.task.dto;

import com.sisa.domain.task.entity.TaskAssignmentStatus;
import java.time.LocalDateTime;

/**
 * 배정 상세 응답.
 *
 * <p>version은 배정(TaskAssignment)의 버전이고, taskVersion은 제목·본문의 원본인 업무(Task)의 버전이다. 업무 지시 번역은
 * taskVersion으로 원문 버전을 비교한다 (TRN-API-05).
 */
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
    Long version,
    Long taskVersion) {}
