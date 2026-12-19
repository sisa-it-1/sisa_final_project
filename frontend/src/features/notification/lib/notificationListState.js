import { NOTIFICATION_PAGE_SIZE } from "./notificationApiContract.js"

export const INITIAL_NOTIFICATION_LIST = Object.freeze({ filter: "all", page: 0 })

export function selectNotificationFilter(current, filter) {
  if (filter !== "all" && filter !== "unread") return current
  return current.filter === filter ? current : { filter, page: 0 }
}

export function notificationListParams({ filter, page }) {
  return { unreadOnly: filter === "unread", page, size: NOTIFICATION_PAGE_SIZE }
}

// Do not show data that belongs to a different requested page.
export function notificationPageNavigation(data, requestedPage) {
  if (!data || data.page !== requestedPage) return null
  const last = Math.max(0, data.totalPages - 1)
  const outOfRange = requestedPage > last
  return {
    outOfRange,
    previous: requestedPage > 0 ? Math.min(requestedPage - 1, last) : null,
    next: requestedPage < last ? requestedPage + 1 : null,
    // Moving to the last valid page always lands on page <= last, so recovery cannot repeat.
    recovery: outOfRange ? last : null,
    displayPage: data.totalPages === 0 ? 0 : requestedPage + 1,
    totalPages: data.totalPages,
    totalElements: data.totalElements,
  }
}

// Which controls an unresolved read operation locks. The reload action is page-level so it
// stays available when the affected notification is no longer on screen (empty or recovered page).
export function notificationControls(flow, fetching = false) {
  const busy = flow.phase !== "idle"
  return {
    busy,
    filterDisabled: busy,
    pagingDisabled: busy || fetching,
    markReadDisabled: busy || flow.denied,
    reconciling: flow.phase === "writing" || flow.phase === "reloading",
    reload: flow.phase === "reloadRequired" ? { reason: flow.reason, errorKey: flow.errorKey } : null,
  }
}
