import { ASSIGNMENT_STATUSES, taskLongId } from "./taskApiContract.js"

export const TASK_PAGE_SIZE = 20
export const INITIAL_TASK_LIST = Object.freeze({ status: "", page: 0 })

// Changing a filter always returns to the first page. Other filters (the assignment branch) are kept.
export function selectTaskStatus(current, status) {
  return current.status === status ? current : { ...current, status, page: 0 }
}

export function selectTaskBranch(current, branchId) {
  return (current.branchId ?? "") === branchId ? current : { ...current, branchId, page: 0 }
}

// branchId is only part of the assignment list state. An empty value is not sent.
export function taskListParams({ status, page, branchId }) {
  return { page, size: TASK_PAGE_SIZE, ...(branchId ? { branchId } : {}), ...(status ? { status } : {}) }
}

// Do not show data belonging to a different requested page (including after an
// invalid response). A deleted last page can be recovered with one explicit click.
export function taskPageNavigation(data, requestedPage) {
  if (!data || data.page !== requestedPage) return null
  const last = Math.max(0, data.totalPages - 1)
  const outOfRange = requestedPage > last
  return {
    outOfRange,
    previous: requestedPage > 0 ? Math.min(requestedPage - 1, last) : null,
    next: requestedPage < last ? requestedPage + 1 : null,
    recovery: outOfRange ? last : null,
    displayPage: data.totalPages === 0 ? 0 : requestedPage + 1,
    totalPages: data.totalPages,
    totalElements: data.totalElements,
  }
}

// --- Assignment list URL filters (/assignments?branchId=..&status=..) ---
// The URL is untrusted input. Only the branch and status filters are read from it; the company always
// comes from the TenantRequired outlet. The backend still decides which assignments are visible.
export const ASSIGNMENT_URL_FILTERS = Object.freeze(["branchId", "status"])

function single(searchParams, name) {
  const values = searchParams.getAll(name)
  if (values.length === 0) return { value: "" }
  // Duplicated parameters are ambiguous: never pick one of them silently.
  if (values.length > 1) return { error: true }
  return { value: values[0] }
}

// Returns the filter, or the names of invalid parameters. An invalid filter is never widened to
// "all branches" or "all statuses": the caller shows an error and requests nothing.
export function parseAssignmentListSearch(searchParams) {
  const invalid = []
  const branch = single(searchParams, "branchId")
  let branchId = ""
  if (branch.error) invalid.push("branchId")
  else if (branch.value !== "") {
    try {
      branchId = taskLongId(branch.value, "branchId")
    } catch {
      invalid.push("branchId")
    }
  }
  const statusParam = single(searchParams, "status")
  let status = ""
  if (statusParam.error) invalid.push("status")
  else if (statusParam.value !== "") {
    if (ASSIGNMENT_STATUSES.includes(statusParam.value)) status = statusParam.value
    else invalid.push("status")
  }
  return invalid.length ? { invalid, filter: null } : { invalid, filter: { branchId, status } }
}

// Query string for the assignment list. Values are validated again so a link can never carry
// an unsupported status or a rounded branch ID.
export function assignmentListSearch({ branchId = "", status = "" } = {}) {
  const params = new URLSearchParams()
  if (branchId !== "" && branchId != null) params.set("branchId", taskLongId(branchId, "branchId"))
  if (status !== "" && status != null) {
    if (!ASSIGNMENT_STATUSES.includes(status)) throw new TypeError("Invalid assignment status")
    params.set("status", status)
  }
  const text = params.toString()
  return text ? `?${text}` : ""
}

export function assignmentListPath(filter) {
  return `/assignments${assignmentListSearch(filter)}`
}
