package com.sisa.domain.task.dto;

import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskStatus;

public record TaskCancelResponse(Long id, TaskStatus status, Long version) {

  public static TaskCancelResponse from(Task task) {
    return new TaskCancelResponse(task.getId(), task.getStatus(), task.getVersion());
  }
}
