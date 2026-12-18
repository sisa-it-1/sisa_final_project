package com.sisa.domain.task.api;

/**
 * Internal locking contract for expired report attachment cleanup.
 *
 * <p>The caller must already have an active read-write transaction. Task and Assignment locks are
 * retained until that transaction ends.
 *
 * <p>This contract does not grant user authorization, expose assignment data, or permit changing
 * assignment state. Never expose it through a user-facing API.
 */
public interface AssignmentAttachmentCleanupAccess {

  void lockForAttachmentCleanup(Long tenantId, Long assignmentId);
}
