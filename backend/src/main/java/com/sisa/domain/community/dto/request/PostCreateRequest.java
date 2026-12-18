package com.sisa.domain.community.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 投稿作成のリクエスト */
public record PostCreateRequest(
    @NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 10000) String content) {}
