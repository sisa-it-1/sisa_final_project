import { notificationLongId } from "./notificationApiContract.js"

// Only the already-authorized TenantRequired outlet context supplies these values.
// Never derive the user or tenant from a URL or a tenant list.
export function notificationQueryScope(context) {
  let userId = null
  let tenantId = null
  try {
    if (context?.userId != null && context?.tenantId != null) {
      userId = notificationLongId(context.userId, "userId")
      tenantId = notificationLongId(context.tenantId, "tenantId")
    }
  } catch {
    // An invalid or rounded ID must never enable a notification request.
    userId = null
    tenantId = null
  }
  const ready = userId !== null && tenantId !== null
  const baseKey = ["notifications", userId, tenantId]

  return {
    ready,
    userId,
    tenantId,
    baseKey,
    listKey: params => [...baseKey, "list", params],
  }
}
