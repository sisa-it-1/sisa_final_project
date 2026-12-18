package com.sisa.domain.community.dto.response;

import com.sisa.domain.community.entity.Post;
import java.time.Instant;

/** 投稿一覧の 1 行。本文は含めない。 */
public record PostSummaryResponse(
    String id, String title, AuthorResponse author, long commentCount, Instant createdAt) {

  public static PostSummaryResponse from(Post post, AuthorResponse author, long commentCount) {
    return new PostSummaryResponse(
        String.valueOf(post.getId()),
        post.getTitle(),
        author,
        commentCount,
        ResponseTimes.toUtc(post.getCreatedAt()));
  }
}
