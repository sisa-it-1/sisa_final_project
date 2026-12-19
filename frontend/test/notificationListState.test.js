import assert from "node:assert/strict"
import { test } from "node:test"
import {
  INITIAL_NOTIFICATION_LIST,
  notificationControls,
  notificationListParams,
  notificationPageNavigation,
  selectNotificationFilter,
} from "../src/features/notification/lib/notificationListState.js"
import { notificationQueryScope } from "../src/features/notification/lib/notificationQueryScope.js"
import { canRetryNotificationRead, getNotificationErrorKey, isNotificationAccessRevoked } from "../src/features/notification/lib/notificationErrors.js"

const data = (page, totalPages, totalElements) => ({ page, size: 20, totalPages, totalElements, items: [] })

test("default list is all notifications, first page, size 20", () => {
  assert.deepEqual(notificationListParams(INITIAL_NOTIFICATION_LIST), { unreadOnly: false, page: 0, size: 20 })
  assert.deepEqual(notificationListParams({ filter: "unread", page: 3 }), { unreadOnly: true, page: 3, size: 20 })
})

test("changing the filter resets the page; the same filter keeps it; unknown filters are ignored", () => {
  assert.deepEqual(selectNotificationFilter({ filter: "all", page: 4 }, "unread"), { filter: "unread", page: 0 })
  assert.deepEqual(selectNotificationFilter({ filter: "unread", page: 2 }, "all"), INITIAL_NOTIFICATION_LIST)
  const same = { filter: "unread", page: 2 }
  assert.equal(selectNotificationFilter(same, "unread"), same)
  assert.equal(selectNotificationFilter(same, "everything"), same)
})

test("page navigation is zero-based and rejects data of another page", () => {
  const nav = notificationPageNavigation(data(0, 2, 21), 0)
  assert.equal(nav.previous, null)
  assert.equal(nav.next, 1)
  assert.equal(nav.displayPage, 1)
  assert.equal(notificationPageNavigation(data(1, 2, 21), 0), null)
  assert.equal(notificationPageNavigation(undefined, 0), null)
  const last = notificationPageNavigation(data(2, 3, 41), 2)
  assert.equal(last.next, null)
  assert.equal(last.previous, 1)
})

test("an empty first page is not out of range", () => {
  const nav = notificationPageNavigation(data(0, 0, 0), 0)
  assert.equal(nav.outOfRange, false)
  assert.equal(nav.recovery, null)
  assert.equal(nav.displayPage, 0)
})

test("an emptied unread page recovers to the last valid page and the recovery target is never out of range", () => {
  const nav = notificationPageNavigation(data(2, 2, 40), 2)
  assert.equal(nav.outOfRange, true)
  assert.equal(nav.recovery, 1)
  assert.equal(notificationPageNavigation(data(1, 2, 40), 1).recovery, null)
  // Everything became read: recover to page 0, which can never recover again.
  const none = notificationPageNavigation(data(3, 0, 0), 3)
  assert.equal(none.recovery, 0)
  assert.equal(notificationPageNavigation(data(0, 0, 0), 0).recovery, null)
  // A chain of shrinking responses strictly decreases and terminates.
  let page = 9
  for (let step = 0; step < 20; step++) {
    const next = notificationPageNavigation(data(page, Math.max(0, page - 1), 0), page)?.recovery
    if (next === null) break
    assert.ok(next < page)
    page = next
  }
  assert.equal(page, 0)
})

test("query scope requires user and a valid selected company, and never enables a rounded id", () => {
  for (const context of [undefined, null, {}, { userId: 1 }, { tenantId: "7" }, { userId: 1, tenantId: null },
    { userId: 1, tenantId: 2 ** 53 }, { userId: "x", tenantId: "7" }, { userId: 1, tenantId: 0 }]) {
    const scope = notificationQueryScope(context)
    assert.equal(scope.ready, false)
    assert.equal(scope.tenantId, null)
  }
})

test("query keys include user, tenant, filter and page, and differ between scopes", () => {
  const a = notificationQueryScope({ userId: 1, tenantId: "7" })
  const key = a.listKey({ unreadOnly: false, page: 0, size: 20 })
  assert.deepEqual(key, ["notifications", "1", "7", "list", { unreadOnly: false, page: 0, size: 20 }])
  const others = [
    notificationQueryScope({ userId: 1, tenantId: "8" }).listKey({ unreadOnly: false, page: 0, size: 20 }),
    notificationQueryScope({ userId: 2, tenantId: "7" }).listKey({ unreadOnly: false, page: 0, size: 20 }),
    a.listKey({ unreadOnly: true, page: 0, size: 20 }),
    a.listKey({ unreadOnly: false, page: 1, size: 20 }),
  ]
  for (const other of others) assert.notDeepEqual(key, other)
  for (const other of others.slice(0, 2)) assert.notDeepEqual(other.slice(0, 3), a.baseKey)
})

test("error mapping covers backend codes, revocation and retry policy", () => {
  assert.equal(getNotificationErrorKey({ code: "NTF_NOT_FOUND" }), "notification.errors.notFound")
  assert.equal(getNotificationErrorKey({ code: "NTF_INVALID_PAGE" }), "notification.errors.invalidPage")
  assert.equal(getNotificationErrorKey({ status: 500 }), "errors.common.internalServerError")
  assert.equal(getNotificationErrorKey(new TypeError("x")), "errors.unknown")
  assert.equal(isNotificationAccessRevoked({ status: 401 }), true)
  assert.equal(isNotificationAccessRevoked({ status: 403 }), true)
  assert.equal(isNotificationAccessRevoked({ status: 404 }), false)
  assert.equal(canRetryNotificationRead({ status: 500 }), true)
  assert.equal(canRetryNotificationRead({ status: 403 }), false)
  assert.equal(canRetryNotificationRead({ kind: "cancelled" }), false)
})

const flowState = overrides => ({ phase: "idle", id: null, reason: null, errorKey: null, denied: false, rejection: null, notice: null, ...overrides })

test("filter and paging are locked while a read operation is unresolved and free otherwise", () => {
  const idle = notificationControls(flowState())
  assert.equal(idle.filterDisabled, false)
  assert.equal(idle.pagingDisabled, false)
  assert.equal(idle.markReadDisabled, false)
  assert.equal(idle.reload, null)
  assert.equal(notificationControls(flowState(), true).pagingDisabled, true)
  for (const phase of ["writing", "reloading", "reloadRequired"]) {
    const controls = notificationControls(flowState({ phase, id: "1", reason: "committed" }))
    assert.equal(controls.filterDisabled, true, phase)
    assert.equal(controls.pagingDisabled, true, phase)
    assert.equal(controls.markReadDisabled, true, phase)
  }
  assert.equal(notificationControls(flowState({ denied: true })).markReadDisabled, true)
})

test("the reload action is page-level: offered for every unresolved reason independent of visible items", () => {
  for (const reason of ["committed", "stale", "uncertain", "notFound", "conflict"]) {
    const controls = notificationControls(flowState({ phase: "reloadRequired", id: "7", reason, errorKey: "errors.unknown" }))
    assert.equal(controls.reload.reason, reason)
  }
  assert.equal(notificationControls(flowState({ phase: "reloading", id: "7", reason: "committed" })).reload, null)
  assert.equal(notificationControls(flowState({ phase: "reloading", id: "7", reason: "committed" })).reconciling, true)
})
