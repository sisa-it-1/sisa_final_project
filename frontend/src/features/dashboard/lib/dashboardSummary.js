import { formatDateTime } from "../../../lib/formatDateTime.js"
import { DASHBOARD_STATUS_FIELDS } from "./dashboardApiContract.js"

// Dashboard count field -> task_assignments status (the existing StatusBadge mapping and labels).
export const DASHBOARD_FIELD_STATUS = Object.freeze({
  assignedCount: "ASSIGNED",
  inReviewCount: "IN_REVIEW",
  approvedCount: "APPROVED",
  rejectedCount: "REJECTED",
  cancelledCount: "CANCELLED",
})

const SUM_FIELDS = Object.freeze(["totalCount", ...DASHBOARD_STATUS_FIELDS])

// Same contract as the backend DashboardBranchResponse:
// approved / (total - cancelled) * 100, BigDecimal scale 2 HALF_UP, and 0 when the denominator is 0.
// Integer arithmetic with BigInt so neither rounding nor large counts produce a different value.
export function weightedCompletionRate(approvedCount, totalCount, cancelledCount) {
  const approved = BigInt(approvedCount)
  const denominator = BigInt(totalCount) - BigInt(cancelledCount)
  if (denominator <= 0n) return 0
  const hundredths = (approved * 20000n + denominator) / (2n * denominator)
  return Number(hundredths) / 100
}

// Totals over the branches the API returned for the current user and company only.
// Never an average of the branch rates. Returns null when a total cannot be represented exactly.
export function summarizeDashboard(branches) {
  if (!Array.isArray(branches)) return null
  const sums = Object.fromEntries(SUM_FIELDS.map(field => [field, 0n]))
  for (const branch of branches) {
    for (const field of SUM_FIELDS) sums[field] += BigInt(branch[field])
  }
  const result = { branchCount: branches.length }
  for (const field of SUM_FIELDS) {
    const value = Number(sums[field])
    if (!Number.isSafeInteger(value)) return null
    result[field] = value
  }
  result.completionRate = weightedCompletionRate(sums.approvedCount, sums.totalCount, sums.cancelledCount)
  return result
}

// Share of each status in a branch (or the summary), for the stacked bar only. The exact counts are
// always shown as text next to it.
export function statusShares(counts) {
  const total = counts?.totalCount
  return DASHBOARD_STATUS_FIELDS.map(field => ({
    field,
    status: DASHBOARD_FIELD_STATUS[field],
    count: counts?.[field] ?? 0,
    percent: Number.isSafeInteger(total) && total > 0 ? (counts[field] / total) * 100 : 0,
  }))
}

// "Last fetched" is the time this browser received the data (TanStack Query dataUpdatedAt),
// not the time the data changed on the server.
export function formatFetchedAt(dataUpdatedAt, language) {
  if (!Number.isSafeInteger(dataUpdatedAt) || dataUpdatedAt <= 0) return null
  return formatDateTime(new Date(dataUpdatedAt).toISOString(), language)
}
