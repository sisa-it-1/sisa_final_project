export const TASK_PAGE_SIZE = 20
export const INITIAL_TASK_LIST = Object.freeze({ status: "", page: 0 })

export function selectTaskStatus(current, status) {
  return current.status === status ? current : { status, page: 0 }
}

export function taskListParams({ status, page }) {
  return { page, size: TASK_PAGE_SIZE, ...(status ? { status } : {}) }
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
