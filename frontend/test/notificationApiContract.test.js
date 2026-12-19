import assert from "node:assert/strict"
import { test } from "node:test"
import {
  NotificationResponseError,
  createNotificationApi,
  formatNotificationTime,
  normalizeNotificationPage,
  notificationLongId,
  parseUtcTimestamp,
} from "../src/features/notification/lib/notificationApiContract.js"

const row = overrides => ({
  id: 501, assignmentId: 301, reportId: null, eventType: "TASK_ASSIGNED",
  message: "新しい業務が割り当てられました", createdAt: "2026-01-01T10:00:00.123456", readAt: null, ...overrides,
})
const page = (items = [row()], overrides = {}) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1, ...overrides })
const unexpected = () => assert.fail("Unexpected transport call")

test("list request uses GET /notifications with exact params and the abort signal", async () => {
  const calls = []
  const signal = new AbortController().signal
  const api = createNotificationApi({
    get: async (...args) => { calls.push(args); return page([row()], { page: args[1].params.page }) },
    patch: unexpected,
  })
  await api.getNotifications({ unreadOnly: true, page: 2, size: 20 }, signal)
  await api.getNotifications()
  assert.equal(calls[0][0], "/notifications")
  assert.deepEqual(calls[0][1].params, { unreadOnly: true, page: 2, size: 20 })
  assert.equal(calls[0][1].signal, signal)
  assert.deepEqual(calls[1][1].params, { unreadOnly: false, page: 0, size: 20 })
  assert.equal(calls[0].length, 2)
})

test("invalid list parameters are rejected before any request", async () => {
  const api = createNotificationApi({ get: unexpected, patch: unexpected })
  for (const params of [{ page: -1 }, { page: 1.5 }, { size: 0 }, { size: 101 }, { unreadOnly: "true" }, { page: 2147483648 }, null]) {
    await assert.rejects(api.getNotifications(params))
  }
})

test("mark-read sends PATCH /notifications/{id}/read with an empty JSON object", async () => {
  const calls = []
  const api = createNotificationApi({
    get: unexpected,
    patch: async (...args) => { calls.push(args); return { id: 501, readAt: "2026-01-01T10:05:00.5" } },
  })
  const result = await api.markRead("501")
  assert.deepEqual(result, { id: "501", readAt: "2026-01-01T10:05:00.5Z" })
  assert.equal(calls[0][0], "/notifications/501/read")
  assert.deepEqual(calls[0][1], {})
  assert.equal(calls.length, 1)
})

test("invalid notification ids never reach the transport or the URL path", async () => {
  const api = createNotificationApi({ get: unexpected, patch: unexpected })
  for (const id of [0, -1, 1.5, "abc", "", null, undefined, 2 ** 53, "9223372036854775808", "1/../2", "01"]) {
    await assert.rejects(api.markRead(id), { name: "NotificationRequestError" })
  }
})

test("Long IDs are kept exact: safe numbers and decimal strings pass, rounded numbers fail", () => {
  assert.equal(notificationLongId(501), "501")
  assert.equal(notificationLongId("9007199254740993"), "9007199254740993")
  assert.equal(notificationLongId("9223372036854775807"), "9223372036854775807")
  assert.throws(() => notificationLongId(Number("9007199254740993")), NotificationResponseError)
  assert.throws(() => notificationLongId(1e21), NotificationResponseError)
})

test("page response keeps server order and normalizes optional fields", () => {
  const result = normalizeNotificationPage(page([
    row({ id: 3, reportId: 9, eventType: "REPORT_APPROVED", readAt: "2026-01-01T11:00:00Z" }),
    row({ id: 2 }),
    row({ id: "1" }),
  ]))
  assert.deepEqual(result.items.map(item => item.id), ["3", "2", "1"])
  assert.equal(result.items[0].reportId, "9")
  assert.equal(result.items[1].reportId, null)
  assert.equal(result.items[1].readAt, null)
  assert.equal(result.items[1].createdAt, "2026-01-01T10:00:00.123456Z")
  assert.equal(result.items[0].readAt, "2026-01-01T11:00:00Z")
})

test("unknown server fields are never copied to the UI model", () => {
  const [item] = normalizeNotificationPage(page([row({ tenantId: 1, recipientUserId: 2, eventKey: "x" })])).items
  assert.deepEqual(Object.keys(item).sort(), ["assignmentId", "createdAt", "eventType", "id", "message", "readAt", "reportId"])
})

test("every documented event type is accepted and unknown ones are rejected", () => {
  for (const eventType of ["TASK_ASSIGNED", "REPORT_SUBMITTED", "REPORT_APPROVED", "REPORT_REJECTED"]) {
    assert.equal(normalizeNotificationPage(page([row({ eventType })])).items[0].eventType, eventType)
  }
  assert.throws(() => normalizeNotificationPage(page([row({ eventType: "OTHER" })])), NotificationResponseError)
})

test("malformed page responses are rejected", () => {
  const bad = [
    null, [], "x", { ...page(), items: null }, { ...page(), items: {} },
    page([row({ id: 0 })]), page([row({ id: 2 ** 53 })]), page([row({ assignmentId: null })]), page([row({ reportId: 0 })]),
    page([row({ message: null })]), page([row({ message: 5 })]),
    page([row({ createdAt: null })]), page([row({ createdAt: "2026-02-30T10:00:00" })]),
    page([row({ createdAt: "2026-01-01T10:00:00+09:00" })]), page([row({ readAt: "yesterday" })]), page([row({ readAt: undefined })]),
    page([row()], { page: -1 }), page([row()], { size: 0 }), page([row()], { size: 101 }), page([row()], { totalPages: -1 }),
    page([row()], { totalElements: "1" }), page([row(), row({ id: 2 })], { size: 1 }), page([row()], { totalElements: 0 }),
  ]
  for (const value of bad) assert.throws(() => normalizeNotificationPage(value), TypeError)
})

test("an empty page is valid", () => {
  const result = normalizeNotificationPage({ items: [], page: 3, size: 20, totalElements: 2, totalPages: 1 })
  assert.deepEqual(result.items, [])
})

test("a malformed successful PATCH response throws a response error, never an HTTP-style rejection", async () => {
  for (const body of [null, {}, { id: 501 }, { id: 501, readAt: null }, { id: 502, readAt: "2026-01-01T10:00:00" },
    { id: 501, readAt: "garbage" }, { id: 2 ** 53, readAt: "2026-01-01T10:00:00" }, "ok", []]) {
    const api = createNotificationApi({ get: unexpected, patch: async () => body })
    await assert.rejects(api.markRead(501), error => error instanceof NotificationResponseError && error.status === undefined)
  }
})

test("timestamps are UTC LocalDateTime strings and display in JST for both languages", () => {
  assert.equal(parseUtcTimestamp("2026-01-01T10:00", "x"), "2026-01-01T10:00Z")
  assert.throws(() => parseUtcTimestamp("2026-13-01T10:00:00", "x"))
  assert.throws(() => parseUtcTimestamp("2026-01-01 10:00:00", "x"))
  const utc = "2026-01-01T15:30:00Z" // 00:30 on 2 January in Tokyo
  assert.match(formatNotificationTime(utc, "ja"), /2026\/01\/02.*0:30/)
  assert.match(formatNotificationTime(utc, "ko"), /2026\. 1\. 2\..*12:30/)
})

test("a response for another page, size or filter is rejected, never shown as the requested list", async () => {
  const request = { unreadOnly: false, page: 2, size: 20 }
  const respond = body => createNotificationApi({ get: async () => body, patch: unexpected }).getNotifications(request)
  await assert.rejects(respond(page([row()], { page: 0 })), NotificationResponseError)
  await assert.rejects(respond(page([row()], { page: 3 })), NotificationResponseError)
  await assert.rejects(respond(page([row()], { page: 2, size: 50 })), NotificationResponseError)
  await assert.rejects(respond(page([], { page: 1, size: 20 })), NotificationResponseError)
  assert.equal((await respond(page([row()], { page: 2 }))).page, 2)
  // Defaults are part of the request: omitted page/size mean page 0, size 20.
  const defaults = body => createNotificationApi({ get: async () => body, patch: unexpected }).getNotifications()
  await assert.rejects(defaults(page([row()], { page: 1 })), NotificationResponseError)
  await assert.rejects(defaults(page([row()], { size: 10 })), NotificationResponseError)
})

test("an unreadOnly response containing a read notification is rejected; the all filter accepts read ones", async () => {
  const mixed = page([row({ id: 2 }), row({ id: 1, readAt: "2026-01-01T10:05:00" })])
  const unread = createNotificationApi({ get: async () => mixed, patch: unexpected })
  await assert.rejects(unread.getNotifications({ unreadOnly: true }), NotificationResponseError)
  const all = createNotificationApi({ get: async () => mixed, patch: unexpected })
  assert.equal((await all.getNotifications({ unreadOnly: false })).items.length, 2)
  const onlyUnread = createNotificationApi({ get: async () => page([row({ id: 2 }), row({ id: 3 })]), patch: unexpected })
  assert.equal((await onlyUnread.getNotifications({ unreadOnly: true })).items.length, 2)
})
