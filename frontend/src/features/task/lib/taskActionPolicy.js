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
