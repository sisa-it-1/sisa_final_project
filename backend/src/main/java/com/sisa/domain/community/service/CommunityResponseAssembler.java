package com.sisa.domain.community.service;

import com.sisa.domain.community.dto.response.AuthorResponse;
import com.sisa.domain.community.dto.response.BoardResponse;
import com.sisa.domain.community.dto.response.CommentResponse;
import com.sisa.domain.community.dto.response.PageResponse;
import com.sisa.domain.community.dto.response.PostResponse;
import com.sisa.domain.community.dto.response.PostSummaryResponse;
import com.sisa.domain.community.entity.Board;
import com.sisa.domain.community.entity.BoardScope;
import com.sisa.domain.community.entity.Comment;
import com.sisa.domain.community.entity.Post;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Service の結果を画面向けの応答に組み立てる。作成者の表示名とコメント数をここで付ける。 */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CommunityResponseAssembler {

  private static final String UNKNOWN_AUTHOR = "不明なユーザー";

  private final UserRepository userRepository;
  private final CommentService commentService;
  private final BranchRepository branchRepository;

  /** 掲示板の応答。店舗掲示板には現在の店舗名を付ける */
  public BoardResponse toBoardResponse(Board board) {
    String branchName =
        board.getScope() == BoardScope.BRANCH
            ? branchRepository
                .findByTenantIdAndId(board.getTenantId(), board.getBranchId())
                .map(Branch::getName)
                .orElse(null)
            : null;
    return BoardResponse.from(board, branchName);
  }

  /** 投稿の詳細・作成・修正の応答 */
  public PostResponse toPostResponse(Post post) {
    AuthorResponse author = authors(List.of(post.getAuthorId())).get(post.getAuthorId());
    long commentCount = commentService.countActive(post.getTenantId(), post.getId());
    return PostResponse.from(post, author, commentCount);
  }

  /** 投稿一覧の応答。作成者の表示名は1回の問い合わせでまとめて取得する */
  public PageResponse<PostSummaryResponse> toPostPage(Page<Post> page) {
    Map<Long, AuthorResponse> authors =
        authors(page.getContent().stream().map(Post::getAuthorId).toList());
    return PageResponse.from(
        page,
        post ->
            PostSummaryResponse.from(
                post,
                authors.get(post.getAuthorId()),
                commentService.countActive(post.getTenantId(), post.getId())));
  }

  /** コメントの作成・修正の応答 */
  public CommentResponse toCommentResponse(Comment comment) {
    AuthorResponse author = authors(List.of(comment.getAuthorId())).get(comment.getAuthorId());
    return CommentResponse.from(comment, author);
  }

  /** コメント一覧の応答 */
  public PageResponse<CommentResponse> toCommentPage(Page<Comment> page) {
    Map<Long, AuthorResponse> authors =
        authors(page.getContent().stream().map(Comment::getAuthorId).toList());
    return PageResponse.from(
        page, comment -> CommentResponse.from(comment, authors.get(comment.getAuthorId())));
  }

  /** 利用者 ID から作成者情報を作る。見つからない利用者は「不明なユーザー」にする */
  private Map<Long, AuthorResponse> authors(Collection<Long> userIds) {
    Map<Long, String> names =
        userRepository.findAllById(new HashSet<>(userIds)).stream()
            .collect(Collectors.toMap(User::getId, User::getDisplayName));
    Map<Long, AuthorResponse> result = new HashMap<>();
    for (Long userId : userIds) {
      result.put(userId, AuthorResponse.of(userId, names.getOrDefault(userId, UNKNOWN_AUTHOR)));
    }
    return result;
  }
}
