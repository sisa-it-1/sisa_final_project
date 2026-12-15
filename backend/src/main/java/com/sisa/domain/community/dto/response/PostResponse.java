package com.sisa.domain.community.dto.response;

import com.sisa.domain.community.entity.Post;
import java.time.Instant;

/** 投稿の詳細・作成・修正の応答。修正と削除では version を送り返してもらう。 */
public record PostResponse(
    String id,
    String boardId,
    String title,
    String content,
    AuthorResponse author,
    long commentCount,
    Long version,
    Instant createdAt,
    Instant updatedAt) {

  public static PostResponse from(Post post, AuthorResponse author, long commentCount) {
    return new PostResponse(
        String.valueOf(post.getId()),
        String.valueOf(post.getBoardId()),
        post.getTitle(),
        post.getContent(),
        author,
        commentCount,
        post.getVersion(),
        ResponseTimes.toUtc(post.getCreatedAt()),
        ResponseTimes.toUtc(post.getUpdatedAt()));
  }
}
