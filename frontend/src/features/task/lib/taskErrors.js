import { getApiErrorKey } from "../../../api/errorMessages.js"

const taskKeys = Object.freeze({
  TASK_NOT_FOUND: "task.errors.notFound",
  TASK_ACCESS_DENIED: "task.errors.forbidden",
  TASK_INVALID_STATUS: "task.errors.invalidStatus",
  TASK_VERSION_CONFLICT: "task.errors.versionConflict",
  TASK_INVALID_TITLE: "task.errors.invalidTitle",
  TASK_INVALID_CONTENT: "task.errors.invalidContent",
  TASK_INVALID_DUE_AT: "task.errors.invalidDueAt",
  TASK_INVALID_BRANCH: "task.errors.invalidBranch",
  TASK_DUPLICATE_BRANCH: "task.errors.duplicateBranch",
})

export function getTaskErrorKey(error) {
  return Object.hasOwn(taskKeys, error?.code) ? taskKeys[error.code] : getApiErrorKey(error)
}

// Do not offer immediate retries for authorization, invalid requests, conflicts,
// or rate limits. Read errors can otherwise be retried explicitly.
export function canRetryTaskRead(error) {
  if (error?.kind === "cancelled") return false
  if (error?.status >= 400 && error.status < 500) return false
  return true
}
