import { dashboardLongId } from "./dashboardApiContract.js"

// Only the already-authorized TenantRequired outlet context supplies these values.
// Never derive the user or tenant from a URL or a tenant list.
export function dashboardQueryScope(context) {
  let userId = null
  let tenantId = null
  try {
    if (context?.userId != null && context?.tenantId != null) {
      userId = dashboardLongId(context.userId, "userId")
      tenantId = dashboardLongId(context.tenantId, "tenantId")
    }
  } catch {
    // An invalid or rounded ID must never enable a dashboard request.
    userId = null
    tenantId = null
  }
  const ready = userId !== null && tenantId !== null

  return {
    ready,
    userId,
    tenantId,
    key: ["dashboard", userId, tenantId],
  }
}
