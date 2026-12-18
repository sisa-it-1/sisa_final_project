package com.sisa.domain.task.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record TaskCancelRequest(@NotNull @PositiveOrZero Long version) {}
