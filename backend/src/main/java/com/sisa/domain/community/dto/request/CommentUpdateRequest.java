package com.sisa.domain.community.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** コメント修正のリクエスト */
public record CommentUpdateRequest(
    @NotBlank @Size(max = 2000) String content, @NotNull Long version) {}
