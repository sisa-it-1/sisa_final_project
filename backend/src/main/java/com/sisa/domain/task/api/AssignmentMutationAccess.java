package com.sisa.domain.task.api;

import com.sisa.domain.task.service.AssignmentActor;

/**
 * Acquires Task and Assignment write locks for a cross-domain mutation.
 *
 * <p>The caller must already have an active read-write transaction. Locks must be acquired before
 * Report or Attachment locks and are held until the caller's transaction completes.
 *
 * <p>The returned view is not a substitute for final action-specific authorization, state or
 * version validation.
 */
public interface AssignmentMutationAccess {

  AssignmentView requireForMutation(AssignmentActor actor, Long assignmentId);
}
