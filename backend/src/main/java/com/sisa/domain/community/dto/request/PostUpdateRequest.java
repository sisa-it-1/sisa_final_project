package com.sisa.domain.community.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 投稿修正のリクエスト。null の項目は変更しない */
public record PostUpdateRequest(
    @Size(min = 1, max = 200) String title,
    @Size(min = 1, max = 10000) String content,
    @NotNull Long version) {}
