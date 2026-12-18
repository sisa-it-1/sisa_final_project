package com.sisa.domain.community.dto.request;

import jakarta.validation.constraints.NotBlank;

/** 翻訳のリクエスト。対応言語の確認は TranslationService で行う */
public record TranslationRequest(@NotBlank String targetLanguage) {}
