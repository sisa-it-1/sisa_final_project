// TaskPublishService currently permits editing, publishing and cancellation
// of DRAFT tasks only. PUBLISHED cancellation is not implemented in the BE.
export function canMutateDraft(status) {
  return status === "DRAFT"
}

// AssignmentService additionally verifies the parent task is PUBLISHED,
// membership, branch management and version. The detail DTO has assignment
// status but no parent task status or assignee-management capability.
export function canChangeAssignment(status) {
  return status === "ASSIGNED"
}

// Mirrors taskLongId/version in taskApiContract.js without throwing: a Java
// Long as a safe integer number or an exact decimal string. Version may be 0.
const LONG_MAX = 9223372036854775807n

function reportLongText(value, allowZero) {
  if (typeof value === "number" && !Number.isSafeInteger(value)) return null
  if (typeof value !== "number" && typeof value !== "string") return null
  const text = String(value)
  if (allowZero && text === "0") return text
  if (!/^[1-9]\d{0,18}$/.test(text) || BigInt(text) > LONG_MAX) return null
  return text
}

// canSubmit is a UI hint only. ReportService re-checks EXECUTE_TASK,
// membership, assignment status and version on submission.
export function reportSubmitPath(assignment) {
  if (assignment?.canSubmit !== true) return null
  const assignmentId = reportLongText(assignment.id, false)
  const assignmentVersion = reportLongText(assignment.version, true)
  if (assignmentId === null || assignmentVersion === null) return null
  return `/app/reports?${new URLSearchParams({ assignmentId, assignmentVersion })}`
}

const REPORTED_ASSIGNMENT_STATUSES = new Set(["IN_REVIEW", "APPROVED", "REJECTED"])

export function reportHistoryPath(assignment) {
  if (!REPORTED_ASSIGNMENT_STATUSES.has(assignment?.status)) return null
  const assignmentId = reportLongText(assignment.id, false)
  if (assignmentId === null) return null
  return `/app/reports?${new URLSearchParams({ assignmentId })}`
}
