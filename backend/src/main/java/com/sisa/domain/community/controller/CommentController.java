package com.sisa.domain.community.controller;

import com.sisa.domain.community.dto.request.CommentCreateRequest;
import com.sisa.domain.community.dto.request.CommentUpdateRequest;
import com.sisa.domain.community.dto.response.CommentResponse;
import com.sisa.domain.community.dto.response.PageResponse;
import com.sisa.domain.community.entity.Comment;
import com.sisa.domain.community.service.CommentService;
import com.sisa.domain.community.service.CommunityResponseAssembler;
import com.sisa.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** コメントの API。会社 ID はログイン情報の選択中の会社から取得する。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class CommentController {

  private final CommentService commentService;
  private final CommunityResponseAssembler assembler;

  /** COM-API-08 コメント一覧 */
  @GetMapping("/posts/{postId}/comments")
  public PageResponse<CommentResponse> list(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long postId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    Page<Comment> comments =
        commentService.list(user.requireTenantId(), user.userId(), postId, page, size);
    return assembler.toCommentPage(comments);
  }

  /** COM-API-09 コメント作成 */
  @PostMapping("/posts/{postId}/comments")
  public ResponseEntity<CommentResponse> create(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long postId,
      @Valid @RequestBody CommentCreateRequest request) {
    Comment comment =
        commentService.create(user.requireTenantId(), user.userId(), postId, request.content());
    return ResponseEntity.created(URI.create("/api/comments/" + comment.getId()))
        .body(assembler.toCommentResponse(comment));
  }

  /** COM-API-10 コメント修正 */
  @PatchMapping("/comments/{commentId}")
  public CommentResponse edit(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long commentId,
      @Valid @RequestBody CommentUpdateRequest request) {
    Comment comment =
        commentService.edit(
            user.requireTenantId(), user.userId(), commentId, request.version(), request.content());
    return assembler.toCommentResponse(comment);
  }

  /** COM-API-11 コメント削除 */
  @DeleteMapping("/comments/{commentId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long commentId,
      @RequestParam Long version) {
    commentService.delete(user.requireTenantId(), user.userId(), commentId, version);
  }
}
