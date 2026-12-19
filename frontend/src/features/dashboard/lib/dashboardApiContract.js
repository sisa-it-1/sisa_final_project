// Java Long identifiers must never be rounded by JavaScript's Number conversion.
const LONG_MAX = 9223372036854775807n

// Order used for display. total = the sum of these five current assignment statuses.
export const DASHBOARD_STATUS_FIELDS = Object.freeze([
  "assignedCount",
  "inReviewCount",
  "approvedCount",
  "rejectedCount",
  "cancelledCount",
])

export class DashboardResponseError extends TypeError {
  constructor(field) {
    super(`Invalid dashboard API field: ${field}`)
    this.name = "DashboardResponseError"
  }
}

function invalid(field) {
  throw new DashboardResponseError(field)
}

export function dashboardLongId(value, field = "id") {
  if (typeof value === "number" && !Number.isSafeInteger(value)) invalid(field)
  if (typeof value !== "number" && typeof value !== "string") invalid(field)
  const text = String(value)
  if (!/^[1-9]\d{0,18}$/.test(text) || BigInt(text) > LONG_MAX) invalid(field)
  return text
}

function record(value, field) {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid(field)
  return value
}

function count(value, field) {
  if (!Number.isSafeInteger(value) || value < 0) invalid(field)
  return value
}

// BigDecimal(scale 2) arrives as a JSON number between 0 and 100.
function rate(value) {
  if (typeof value !== "number" || !Number.isFinite(value) || value < 0 || value > 100) invalid("completionRate")
  return value
}

function branch(value) {
  const row = record(value, "branch")
  if (typeof row.branchName !== "string" || !row.branchName.trim()) invalid("branchName")
  const result = {
    branchId: dashboardLongId(row.branchId, "branchId"),
    branchName: row.branchName,
    totalCount: count(row.totalCount, "totalCount"),
  }
  let sum = 0
  for (const field of DASHBOARD_STATUS_FIELDS) {
    result[field] = count(row[field], field)
    sum += result[field]
  }
  if (sum !== result.totalCount) invalid("totalCount")
  result.completionRate = rate(row.completionRate)
  // Explicit fields only: tenant, membership or user identifiers never reach the UI.
  return result
}

export function normalizeDashboard(value) {
  const result = record(value, "dashboard")
  if (!Array.isArray(result.branches)) invalid("branches")
  const branches = result.branches.map(branch)
  if (new Set(branches.map(item => item.branchId)).size !== branches.length) invalid("branchId")
  return { branches }
}

// Use only the existing protected transport. Inject it for contract tests.
export function createDashboardApi(client) {
  return {
    async getDashboard(tenantId, signal) {
      let id
      try {
        id = dashboardLongId(tenantId, "tenantId")
      } catch {
        // Nothing was sent: an invalid tenant never reaches the network.
        throw Object.assign(new Error("Invalid tenant id"), { name: "DashboardRequestError" })
      }
      return normalizeDashboard(await client.get(`/tenants/${id}/dashboard`, { signal }))
    },
  }
}

const formatters = new Map()

export function formatCompletionRate(value, language) {
  const locale = language === "ko" ? "ko-KR" : "ja-JP"
  if (!formatters.has(locale)) {
    formatters.set(locale, new Intl.NumberFormat(locale, {
      style: "percent",
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    }))
  }
  return formatters.get(locale).format(value / 100)
}
