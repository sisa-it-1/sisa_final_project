package com.sisa.domain.task.error;

import com.sisa.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum TaskErrorCode implements ErrorCode {
  TASK_NOT_FOUND(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", "Task not found."),

  TASK_ACCESS_DENIED(
      HttpStatus.FORBIDDEN,
      "TASK_ACCESS_DENIED",
      "You do not have permission to access this task."),

  TASK_INVALID_STATUS(
      HttpStatus.CONFLICT, "TASK_INVALID_STATUS", "Task status does not allow this operation."),

  TASK_VERSION_CONFLICT(HttpStatus.CONFLICT, "TASK_VERSION_CONFLICT", "Task version conflict."),

  TASK_INVALID_TITLE(HttpStatus.BAD_REQUEST, "TASK_INVALID_TITLE", "Task title is invalid."),

  TASK_INVALID_CONTENT(HttpStatus.BAD_REQUEST, "TASK_INVALID_CONTENT", "Task content is invalid."),

  TASK_INVALID_DUE_AT(
      HttpStatus.BAD_REQUEST, "TASK_INVALID_DUE_AT", "Task due date must be in the future."),

  TASK_INVALID_BRANCH(
      HttpStatus.BAD_REQUEST,
      "TASK_INVALID_BRANCH",
      "One or more branches are invalid or inactive."),

  TASK_DUPLICATE_BRANCH(
      HttpStatus.BAD_REQUEST, "TASK_DUPLICATE_BRANCH", "Duplicate branch IDs are not allowed.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
