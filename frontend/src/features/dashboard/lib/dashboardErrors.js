import { getApiErrorKey } from "../../../api/errorMessages.js"
import { DashboardResponseError } from "./dashboardApiContract.js"

export function getDashboardErrorKey(error) {
  // A malformed 2xx body is not an HTTP problem.
  if (error instanceof DashboardResponseError) return "dashboard.errors.invalidResponse"
  return getApiErrorKey(error)
}

// Access revocation: 401/403, or the selected company is no longer active.
// Hide cached figures and stop requesting until the company is selected again.
export function isDashboardAccessRevoked(error) {
  if (error?.status === 401 || error?.status === 403) return true
  return error?.status === 404 && error?.code === "ORG_NOT_FOUND"
}

// Authorization, invalid requests and rate limits are not retried immediately.
export function canRetryDashboard(error) {
  if (error?.kind === "cancelled") return false
  if (error?.status >= 400 && error.status < 500) return false
  return true
}
