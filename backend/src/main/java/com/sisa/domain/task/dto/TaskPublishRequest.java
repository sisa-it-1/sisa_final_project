package com.sisa.domain.task.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;

public record TaskPublishRequest(
    @NotEmpty List<@NotNull @Positive Long> branchIds, @NotNull @PositiveOrZero Long version) {}
