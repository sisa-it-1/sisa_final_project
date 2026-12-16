package com.sisa.domain.community.dto.response;

import com.sisa.domain.community.entity.Comment;
import com.sisa.domain.translation.TranslationResult;

/** コメントの翻訳結果。 */
public record CommentTranslationResponse(
    String commentId, Long sourceVersion, String targetLanguage, String translatedContent) {

  public static CommentTranslationResponse of(Comment comment, TranslationResult content) {
    return new CommentTranslationResponse(
        String.valueOf(comment.getId()),
        comment.getVersion(),
        content.targetLanguage().getCode(),
        content.translatedText());
  }
}
