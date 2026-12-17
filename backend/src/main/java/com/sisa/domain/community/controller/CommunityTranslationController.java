package com.sisa.domain.community.controller;

import com.sisa.domain.community.dto.request.TranslationRequest;
import com.sisa.domain.community.dto.response.CommentTranslationResponse;
import com.sisa.domain.community.dto.response.PostTranslationResponse;
import com.sisa.domain.community.service.CommunityTranslationService;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 投稿・コメントの翻訳 API。翻訳文は保存せず、その都度返す。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class CommunityTranslationController {

  private final CommunityTranslationService translationService;

  /** TRN-API-01 投稿の翻訳 */
  @PostMapping("/posts/{postId}/translations")
  public PostTranslationResponse translatePost(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long postId,
      @Valid @RequestBody TranslationRequest request) {
    return translationService.translatePost(
        user.requireTenantId(), user.userId(), postId, request.targetLanguage());
  }

  /** TRN-API-02 コメントの翻訳 */
  @PostMapping("/comments/{commentId}/translations")
  public CommentTranslationResponse translateComment(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long commentId,
      @Valid @RequestBody TranslationRequest request) {
    return translationService.translateComment(
        user.requireTenantId(), user.userId(), commentId, request.targetLanguage());
  }
}
