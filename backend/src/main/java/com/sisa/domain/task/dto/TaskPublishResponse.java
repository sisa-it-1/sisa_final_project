package com.sisa.domain.task.dto;

import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskStatus;
import java.util.List;

public record TaskPublishResponse(
    Long taskId, TaskStatus status, Long version, List<Long> assignmentIds) {

  public static TaskPublishResponse from(Task task, List<TaskAssignment> assignments) {
    return new TaskPublishResponse(
        task.getId(),
        task.getStatus(),
        task.getVersion(),
        assignments.stream().map(TaskAssignment::getId).toList());
  }
}
