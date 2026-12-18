package com.sisa.domain.task.dto;

import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskStatus;
import java.time.LocalDateTime;

public record TaskSummary(
    Long id, String title, LocalDateTime dueAt, TaskStatus status, Long version) {

  public static TaskSummary from(Task task) {
    return new TaskSummary(
        task.getId(), task.getTitle(), task.getDueAt(), task.getStatus(), task.getVersion());
  }
}
