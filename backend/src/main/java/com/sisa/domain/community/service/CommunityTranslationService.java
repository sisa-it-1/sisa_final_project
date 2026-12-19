package com.sisa.domain.community.service;

import com.sisa.domain.community.dto.response.CommentTranslationResponse;
import com.sisa.domain.community.dto.response.PostTranslationResponse;
import com.sisa.domain.community.entity.Comment;
import com.sisa.domain.community.entity.Post;
import com.sisa.domain.community.error.CommunityErrorCode;
import com.sisa.domain.community.repository.CommentRepository;
import com.sisa.domain.translation.Language;
import com.sisa.domain.translation.TranslationResult;
import com.sisa.domain.translation.ratelimit.TranslationRateLimiter;
import com.sisa.domain.translation.service.TranslationService;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 投稿・コメントを共通の TranslationService で翻訳する。
 *
 * <p>翻訳は外部 API を待つため、DB のトランザクションの外で呼ぶ（原文の取得だけ短いトランザクションで行う）。 翻訳に失敗しても投稿・コメントは変更しない。
 *
 * <p>順番は「読む権限の確認 → 翻訳先の言語の確認 → 呼び出し回数の確認 → 翻訳」。権限がない場合と、対応していない言語の場合は回数を数えない。
 * 回数を数えた後に翻訳サービスが失敗しても、回数は戻さない（外部サービスへの繰り返しの呼び出しを防ぐため）。
 */
@Service
@RequiredArgsConstructor
public class CommunityTranslationService {

  private final PostService postService;
  private final CommentRepository commentRepository;
  private final TranslationService translationService;
  private final TranslationRateLimiter rateLimiter;

  /** 投稿のタイトルと本文を翻訳する。投稿がない・削除済み・他社のものなら NOT_FOUND */
  public PostTranslationResponse translatePost(
      Long tenantId, Long userId, Long postId, String targetLanguage) {
    Post post = postService.read(tenantId, userId, postId);
    Language.from(targetLanguage);
    rateLimiter.acquire(userId);
    TranslationResult title = translationService.translate(post.getTitle(), targetLanguage);
    TranslationResult content = translationService.translate(post.getContent(), targetLanguage);
    return PostTranslationResponse.of(post, title, content);
  }

  /** コメントの本文を翻訳する。コメントまたは親の投稿がない・削除済み・他社のものなら NOT_FOUND */
  public CommentTranslationResponse translateComment(
      Long tenantId, Long userId, Long commentId, String targetLanguage) {
    Comment comment =
        commentRepository
            .findActive(tenantId, commentId)
            .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
    postService.read(tenantId, userId, comment.getPostId());
    Language.from(targetLanguage);
    rateLimiter.acquire(userId);
    TranslationResult content = translationService.translate(comment.getContent(), targetLanguage);
    return CommentTranslationResponse.of(comment, content);
  }
}
