package com.sisa.domain.community.dto.response;

/** 投稿・コメントの作成者。画面は id で本人かどうかを判断する。 */
public record AuthorResponse(String id, String displayName) {

  public static AuthorResponse of(Long userId, String displayName) {
    return new AuthorResponse(String.valueOf(userId), displayName);
  }
}
