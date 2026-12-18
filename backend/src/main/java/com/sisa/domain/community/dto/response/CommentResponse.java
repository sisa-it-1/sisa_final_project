package com.sisa.domain.community.dto.response;

import com.sisa.domain.community.entity.Comment;
import java.time.Instant;

/** コメントの応答。修正と削除では version を送り返してもらう。 */
public record CommentResponse(
    String id,
    String postId,
    String content,
    AuthorResponse author,
    Long version,
    Instant createdAt,
    Instant updatedAt) {

  public static CommentResponse from(Comment comment, AuthorResponse author) {
    return new CommentResponse(
        String.valueOf(comment.getId()),
        String.valueOf(comment.getPostId()),
        comment.getContent(),
        author,
        comment.getVersion(),
        ResponseTimes.toUtc(comment.getCreatedAt()),
        ResponseTimes.toUtc(comment.getUpdatedAt()));
  }
}
