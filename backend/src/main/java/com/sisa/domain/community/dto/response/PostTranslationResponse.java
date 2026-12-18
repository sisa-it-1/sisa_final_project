package com.sisa.domain.community.dto.response;

import com.sisa.domain.community.entity.Post;
import com.sisa.domain.translation.TranslationResult;

/** 投稿の翻訳結果。sourceVersion は、どの版の原文を翻訳したかを表す。 */
public record PostTranslationResponse(
    String postId,
    Long sourceVersion,
    String targetLanguage,
    String translatedTitle,
    String translatedContent) {

  public static PostTranslationResponse of(
      Post post, TranslationResult title, TranslationResult content) {
    return new PostTranslationResponse(
        String.valueOf(post.getId()),
        post.getVersion(),
        title.targetLanguage().getCode(),
        title.translatedText(),
        content.translatedText());
  }
}
