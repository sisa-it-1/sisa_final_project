package com.sisa.domain.community.service;

import com.sisa.domain.community.entity.Comment;
import com.sisa.domain.community.entity.Post;
import com.sisa.domain.community.error.CommunityErrorCode;
import com.sisa.domain.community.repository.CommentRepository;
import com.sisa.domain.community.repository.PostRepository;
import com.sisa.domain.organization.access.BranchAction;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * コメントの作成・一覧・修正・削除。
 *
 * <p>投稿の削除と同時に起きても矛盾しないよう、書き込みは「親投稿のロック → 有効確認 → コメントのロック」の順で行う。 Actor の連携までは、会社 ID と利用者 ID
 * を引数で受け取る。
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CommentService {

  private static final int MAX_PAGE_SIZE = 100;

  private final CommentRepository commentRepository;
  private final PostRepository postRepository;
  private final BoardService boardService;

  /** コメントを作成する。作成者は利用者本人 */
  @Transactional
  public Comment create(Long tenantId, Long userId, Long postId, String content) {
    Post post = lockActivePost(tenantId, postId);
    boardService.getAccessibleBoard(tenantId, userId, post.getBoardId(), BranchAction.WRITE_BOARD);
    try {
      return commentRepository.save(Comment.create(tenantId, postId, userId, content));
    } catch (IllegalArgumentException e) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
  }

  /** 投稿のコメント一覧。古い順 */
  public Page<Comment> list(Long tenantId, Long userId, Long postId, int page, int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
    Post post =
        postRepository
            .findByTenantIdAndIdAndDeletedAtIsNull(tenantId, postId)
            .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
    boardService.getAccessibleBoard(tenantId, userId, post.getBoardId(), BranchAction.READ_BOARD);
    PageRequest pageable =
        PageRequest.of(page, size, Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id")));
    return commentRepository.findByTenantIdAndPostIdAndDeletedAtIsNull(tenantId, postId, pageable);
  }

  /** 投稿の有効なコメント数。一覧と同じ条件(削除済みを除く)で数える */
  public long countActive(Long tenantId, Long postId) {
    return commentRepository.countByTenantIdAndPostIdAndDeletedAtIsNull(tenantId, postId);
  }

  /** コメントを修正する。修正後の version を持つコメントを返す */
  @Transactional
  public Comment edit(Long tenantId, Long userId, Long commentId, Long version, String content) {
    Comment comment = findForChange(tenantId, userId, commentId, version);
    try {
      comment.update(content);
    } catch (IllegalArgumentException e) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
    flushOrConflict();
    return comment;
  }

  /** コメントを論理削除する */
  @Transactional
  public void delete(Long tenantId, Long userId, Long commentId, Long version) {
    Comment comment = findForChange(tenantId, userId, commentId, version);
    comment.delete(LocalDateTime.now(ZoneOffset.UTC));
    flushOrConflict();
  }

  /** 修正・削除の前に、親投稿 → コメントの順にロックし、作成者と version を確認する */
  private Comment findForChange(Long tenantId, Long userId, Long commentId, Long version) {
    if (version == null) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
    Long postId =
        commentRepository
            .findActivePostId(tenantId, commentId)
            .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
    Post post = lockActivePost(tenantId, postId);
    Comment comment =
        commentRepository
            .findForUpdate(tenantId, commentId)
            .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
    if (!comment.getAuthorId().equals(userId)) {
      throw new BusinessException(CommunityErrorCode.FORBIDDEN);
    }
    boardService.getAccessibleBoard(tenantId, userId, post.getBoardId(), BranchAction.WRITE_BOARD);
    if (!Objects.equals(comment.getVersion(), version)) {
      throw new BusinessException(CommunityErrorCode.STATE_CONFLICT);
    }
    return comment;
  }

  /** 親投稿をロックし、削除されていないことを確認する */
  private Post lockActivePost(Long tenantId, Long postId) {
    return postRepository
        .findForUpdate(tenantId, postId)
        .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
  }

  /** 変更を DB に送る。同時更新で version が合わなければ 409 にする */
  private void flushOrConflict() {
    try {
      commentRepository.flush();
    } catch (ObjectOptimisticLockingFailureException e) {
      throw new BusinessException(CommunityErrorCode.STATE_CONFLICT);
    }
  }
}
