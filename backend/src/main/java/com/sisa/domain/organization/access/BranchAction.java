package com.sisa.domain.organization.access;

public enum BranchAction {
  VIEW_BRANCH,
  UPDATE_BRANCH,
  VIEW_STAFF,
  MANAGE_MEMBERSHIP,
  INVITE_STAFF,
  VIEW_TASK,
  /** Distribute work from headquarters to an active branch. */
  DISTRIBUTE_TASK,

  /** Assign already-distributed work to a person within the branch. */
  ASSIGN_TASK,
  EXECUTE_TASK,
  REVIEW_TASK,
  READ_BOARD,
  WRITE_BOARD
}
