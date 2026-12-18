package com.sisa.domain.community.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** コメント作成のリクエスト */
public record CommentCreateRequest(@NotBlank @Size(max = 2000) String content) {}
