// Java Long identifiers must never be rounded by JavaScript's Number conversion.
const LONG_MAX = 9223372036854775807n

export const NOTIFICATION_EVENT_TYPES = Object.freeze([
  "TASK_ASSIGNED",
  "REPORT_SUBMITTED",
  "REPORT_APPROVED",
  "REPORT_REJECTED",
])
export const NOTIFICATION_PAGE_SIZE = 20

// A successful PATCH whose body cannot be trusted leaves the write outcome unknown.
// The flow classifies this error as uncertain, never as a confirmed rejection.
export class NotificationResponseError extends TypeError {
  constructor(field) {
    super(`Invalid notification API field: ${field}`)
    this.name = "NotificationResponseError"
  }
}

function invalid(field) {
  throw new NotificationResponseError(field)
}

export function notificationLongId(value, field = "id") {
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

function integer(value, field, min = 0) {
  if (!Number.isSafeInteger(value) || value < min) invalid(field)
  return value
}

function nullableLongId(value, field) {
  return value === null ? null : notificationLongId(value, field)
}

// The backend serializes UTC LocalDateTime without an offset. Accept an explicit Z only.
// Return an unambiguous UTC instant string after checking that the calendar date exists.
export function parseUtcTimestamp(value, field) {
  const match = typeof value === "string"
    ? /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?Z?$/.exec(value)
    : null
  if (!match) invalid(field)
  const [year, month, day, hour, minute, second] = match.slice(1, 7).map(part => Number(part ?? 0))
  const date = new Date(Date.UTC(year, month - 1, day, hour, minute, second))
  if (date.getUTCFullYear() !== year || date.getUTCMonth() !== month - 1 || date.getUTCDate() !== day ||
      date.getUTCHours() !== hour || date.getUTCMinutes() !== minute || date.getUTCSeconds() !== second) {
    invalid(field)
  }
  return value.endsWith("Z") ? value : `${value}Z`
}

function nullableTimestamp(value, field) {
  return value === null ? null : parseUtcTimestamp(value, field)
}

function queryParams(params) {
  record(params, "params")
  const { unreadOnly = false, page = 0, size = NOTIFICATION_PAGE_SIZE } = params
  if (typeof unreadOnly !== "boolean") invalid("unreadOnly")
  integer(page, "page")
  integer(size, "size", 1)
  if (page > 2147483647 || size > 100) invalid("pagination")
  return { unreadOnly, page, size }
}

function notification(value) {
  const row = record(value, "notification")
  if (!NOTIFICATION_EVENT_TYPES.includes(row.eventType)) invalid("eventType")
  if (typeof row.message !== "string") invalid("message")
  // Explicit fields only: unknown server fields never reach the UI.
  return {
    id: notificationLongId(row.id),
    assignmentId: notificationLongId(row.assignmentId, "assignmentId"),
    reportId: nullableLongId(row.reportId, "reportId"),
    eventType: row.eventType,
    message: row.message,
    createdAt: parseUtcTimestamp(row.createdAt, "createdAt"),
    readAt: nullableTimestamp(row.readAt, "readAt"),
  }
}

export function normalizeNotificationPage(value) {
  const result = record(value, "notification page")
  if (!Array.isArray(result.items)) invalid("items")
  const size = integer(result.size, "size", 1)
  if (size > 100 || result.items.length > size) invalid("items")
  const page = {
    items: result.items.map(notification),
    page: integer(result.page, "page"),
    size,
    totalElements: integer(result.totalElements, "totalElements"),
    totalPages: integer(result.totalPages, "totalPages"),
  }
  if (page.items.length > page.totalElements) invalid("totalElements")
  return page
}

export function normalizeReadResult(value, expectedId) {
  const result = record(value, "read result")
  const id = notificationLongId(result.id)
  if (id !== expectedId) invalid("id")
  // The server's first read timestamp is authoritative. A missing one is never invented.
  if (result.readAt === null || result.readAt === undefined) invalid("readAt")
  return { id, readAt: parseUtcTimestamp(result.readAt, "readAt") }
}

// A response for another page, size or filter must never be shown or used to reconcile a write.
function matchRequest(result, request) {
  if (result.page !== request.page) invalid("page")
  if (result.size !== request.size) invalid("size")
  if (request.unreadOnly && result.items.some(item => item.readAt !== null)) invalid("readAt")
  return result
}

// Use only the existing protected transport. Inject it for contract tests.
export function createNotificationApi(client) {
  return {
    async getNotifications(params = {}, signal) {
      const request = queryParams(params)
      return matchRequest(normalizeNotificationPage(await client.get("/notifications", { params: request, signal })), request)
    },
    async markRead(notificationId, signal) {
      let id
      try {
        id = notificationLongId(notificationId, "notificationId")
      } catch {
        // Nothing was sent: report as a plain client-side rejection.
        throw Object.assign(new Error("Invalid notification id"), { name: "NotificationRequestError" })
      }
      const response = await client.patch(`/notifications/${id}/read`, {}, { signal })
      return normalizeReadResult(response, id)
    },
  }
}

const formatters = new Map()

// Notification timestamps are UTC instants shown in JST for every UI language.
export function formatNotificationTime(timestamp, language) {
  const locale = language === "ko" ? "ko-KR" : "ja-JP"
  if (!formatters.has(locale)) {
    formatters.set(locale, new Intl.DateTimeFormat(locale, {
      timeZone: "Asia/Tokyo",
      dateStyle: "medium",
      timeStyle: "short",
    }))
  }
  return formatters.get(locale).format(new Date(timestamp))
}
