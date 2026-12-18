package com.sisa.domain.task.dto;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

public record TaskUpdateRequest(
    @NotNull(message = "Version is required.") @PositiveOrZero(message = "Version must be zero or greater.") Long version,
    @Size(min = 1, max = 200, message = "Title must be between 1 and 200 characters.") String title,
    @Size(max = 10000, message = "Content must be 10000 characters or fewer.") String content,
    @Future(message = "Due date must be in the future.") LocalDateTime dueAt) {}
