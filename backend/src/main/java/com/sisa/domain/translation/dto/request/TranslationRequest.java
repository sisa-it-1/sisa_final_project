package com.sisa.domain.translation.dto.request;

import jakarta.validation.constraints.NotBlank;

public record TranslationRequest(@NotBlank String text, @NotBlank String targetLanguage) {}
