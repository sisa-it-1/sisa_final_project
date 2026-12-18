package com.sisa.domain.community.service;

import com.sisa.domain.community.entity.Post;
import com.sisa.domain.community.error.CommunityErrorCode;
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
 * 投稿の作成・取得・一覧・修正・削除。
 *
 * <p>Actor の連携までは、会社 ID と利用者 ID を引数で受け取る。
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PostService {

  private static final int MAX_PAGE_SIZE = 100;

  private final PostRepository postRepository;
  private final BoardService boardService;

  /** 投稿を作成する。作成者は利用者本人 */
  @Transactional
  public Post create(Long tenantId, Long userId, Long boardId, String title, String content) {
    boardService.getAccessibleBoard(tenantId, userId, boardId, BranchAction.WRITE_BOARD);
    try {
      return postRepository.save(Post.create(tenantId, boardId, userId, title, content));
    } catch (IllegalArgumentException e) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
  }

  /** 削除されていない投稿を取得する。権限は確認しないため、内部の処理だけで使う */
  public Post get(Long tenantId, Long postId) {
    return postRepository
        .findByTenantIdAndIdAndDeletedAtIsNull(tenantId, postId)
        .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
  }

  /** 投稿を読む権限を確認してから取得する。画面から投稿を開くときに使う */
  public Post read(Long tenantId, Long userId, Long postId) {
    Post post = get(tenantId, postId);
    boardService.getAccessibleBoard(tenantId, userId, post.getBoardId(), BranchAction.READ_BOARD);
    return post;
  }

  /** 掲示板の投稿一覧。新しい順 */
  public Page<Post> list(Long tenantId, Long userId, Long boardId, int page, int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
    boardService.getAccessibleBoard(tenantId, userId, boardId, BranchAction.READ_BOARD);
    PageRequest pageable =
        PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    return postRepository.findByTenantIdAndBoardIdAndDeletedAtIsNull(tenantId, boardId, pageable);
  }

  /** 投稿を修正する。null の項目は元のまま。修正後の version を持つ投稿を返す */
  @Transactional
  public Post edit(
      Long tenantId, Long userId, Long postId, Long version, String title, String content) {
    if (title == null && content == null) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
    Post post = findForChange(tenantId, userId, postId, version);
    String newTitle = (title != null) ? title : post.getTitle();
    String newContent = (content != null) ? content : post.getContent();
    try {
      post.update(newTitle, newContent);
    } catch (IllegalArgumentException e) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
    flushOrConflict();
    return post;
  }

  /** 投稿を論理削除する */
  @Transactional
  public void delete(Long tenantId, Long userId, Long postId, Long version) {
    Post post = findForChange(tenantId, userId, postId, version);
    post.delete(LocalDateTime.now(ZoneOffset.UTC));
    flushOrConflict();
  }

  /** 修正・削除の前に、行をロックして作成者と version を確認する */
  private Post findForChange(Long tenantId, Long userId, Long postId, Long version) {
    if (version == null) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
    Post post =
        postRepository
            .findForUpdate(tenantId, postId)
            .orElseThrow(() -> new BusinessException(CommunityErrorCode.NOT_FOUND));
    if (!post.getAuthorId().equals(userId)) {
      throw new BusinessException(CommunityErrorCode.FORBIDDEN);
    }
    boardService.getAccessibleBoard(tenantId, userId, post.getBoardId(), BranchAction.WRITE_BOARD);
    if (!Objects.equals(post.getVersion(), version)) {
      throw new BusinessException(CommunityErrorCode.STATE_CONFLICT);
    }
    return post;
  }

  /** 変更を DB に反映する。commit 時ではなくここで反映し、version の衝突は 409 として返す（意図しない 500 にしない）。 */
  private void flushOrConflict() {
    try {
      postRepository.flush();
    } catch (ObjectOptimisticLockingFailureException e) {
      throw new BusinessException(CommunityErrorCode.STATE_CONFLICT);
    }
  }
}
