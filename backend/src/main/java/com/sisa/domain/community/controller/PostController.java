package com.sisa.domain.community.controller;

import com.sisa.domain.community.dto.request.PostCreateRequest;
import com.sisa.domain.community.dto.request.PostUpdateRequest;
import com.sisa.domain.community.dto.response.PageResponse;
import com.sisa.domain.community.dto.response.PostResponse;
import com.sisa.domain.community.dto.response.PostSummaryResponse;
import com.sisa.domain.community.entity.Post;
import com.sisa.domain.community.service.CommunityResponseAssembler;
import com.sisa.domain.community.service.PostService;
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

/** 投稿の API。会社 ID はログイン情報の選択中の会社から取得する。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class PostController {

  private final PostService postService;
  private final CommunityResponseAssembler assembler;

  /** COM-API-03 投稿一覧 */
  @GetMapping("/boards/{boardId}/posts")
  public PageResponse<PostSummaryResponse> list(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long boardId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    Page<Post> posts = postService.list(user.requireTenantId(), user.userId(), boardId, page, size);
    return assembler.toPostPage(posts);
  }

  /** COM-API-04 投稿作成 */
  @PostMapping("/boards/{boardId}/posts")
  public ResponseEntity<PostResponse> create(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long boardId,
      @Valid @RequestBody PostCreateRequest request) {
    Post post =
        postService.create(
            user.requireTenantId(), user.userId(), boardId, request.title(), request.content());
    return ResponseEntity.created(URI.create("/api/posts/" + post.getId()))
        .body(assembler.toPostResponse(post));
  }

  /** COM-API-05 投稿詳細 */
  @GetMapping("/posts/{postId}")
  public PostResponse get(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long postId) {
    Post post = postService.read(user.requireTenantId(), user.userId(), postId);
    return assembler.toPostResponse(post);
  }

  /** COM-API-06 投稿修正 */
  @PatchMapping("/posts/{postId}")
  public PostResponse edit(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long postId,
      @Valid @RequestBody PostUpdateRequest request) {
    Post post =
        postService.edit(
            user.requireTenantId(),
            user.userId(),
            postId,
            request.version(),
            request.title(),
            request.content());
    return assembler.toPostResponse(post);
  }

  /** COM-API-07 投稿削除 */
  @DeleteMapping("/posts/{postId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(
      @AuthenticationPrincipal AuthenticatedUser user,
      @PathVariable Long postId,
      @RequestParam Long version) {
    postService.delete(user.requireTenantId(), user.userId(), postId, version);
  }
}
