const LONG_MAX = 9223372036854775807n

// Long 型 ID を精度を失わない文字列として検証する。不正な値は null
function longId(value) {
  if (typeof value === "number" && !Number.isSafeInteger(value)) return null
  if (typeof value !== "number" && typeof value !== "string") return null
  const text = String(value)
  if (!/^[1-9]\d{0,18}$/.test(text) || BigInt(text) > LONG_MAX) return null
  return text
}

// TenantRequired の outlet context だけからユーザーと会社を受け取る。
// URL や会社一覧から会社を決めない。キャッシュはユーザーと会社ごとに分ける
export function reportQueryScope(context) {
  let userId = longId(context?.userId)
  let tenantId = longId(context?.tenantId)
  if (userId === null || tenantId === null) {
    userId = null
    tenantId = null
  }
  const ready = userId !== null && tenantId !== null
  const baseKey = ["reports", userId, tenantId]

  return {
    ready,
    userId,
    tenantId,
    baseKey,
    historyKey: (assignmentId, page) => [...baseKey, "history", assignmentId, page],
    detailKey: reportId => [...baseKey, "detail", reportId],
    attachmentKey: attachmentId => [...baseKey, "attachment", attachmentId],
    queueKey: (branchId, page) => [...baseKey, "queue", branchId, page],
  }
}
