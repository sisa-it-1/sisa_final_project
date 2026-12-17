package com.sisa.domain.task.dto;

import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskStatus;
import java.time.LocalDateTime;

public record TaskResponse(
    Long id, String title, String content, LocalDateTime dueAt, TaskStatus status, Long version) {

  public static TaskResponse from(Task task) {
    return new TaskResponse(
        task.getId(),
        task.getTitle(),
        task.getContent(),
        task.getDueAt(),
        task.getStatus(),
        task.getVersion());
  }
}
