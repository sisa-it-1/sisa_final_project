import { taskLongId } from "./taskApiContract.js"

// Only the already-authorized TenantRequired outlet context supplies these values.
export function taskQueryScope(context) {
  const userId = context?.userId ?? null
  const selectedTenant = context?.tenantId
  let tenantId = null
  if (userId && selectedTenant != null) {
    try {
      tenantId = taskLongId(selectedTenant, "tenantId")
    } catch {
      // An invalid or rounded ID must never enable a tenant request.
    }
  }
  const ready = tenantId !== null

  return {
    ready,
    tenantId,
    tasksKey: ["tasks", userId, tenantId],
    assignmentsKey: ["assignments", userId, tenantId],
  }
}
