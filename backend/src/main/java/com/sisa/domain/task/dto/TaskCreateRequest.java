package com.sisa.domain.task.dto;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

public record TaskCreateRequest(
    @NotBlank(message = "업무 제목은 필수입니다.") @Size(max = 200, message = "업무 제목은 200자 이하여야 합니다.") String title,
    @Size(max = 10000, message = "업무 내용은 10000자 이하여야 합니다.") String content,
    @NotNull(message = "마감일은 필수입니다.") @Future(message = "마감일은 현재 시각 이후여야 합니다.") LocalDateTime dueAt) {}
