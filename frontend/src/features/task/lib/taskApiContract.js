// Java Long identifiers must never be rounded by JavaScript's Number conversion.
const LONG_MAX = 9223372036854775807n

export const TASK_STATUSES = Object.freeze(["DRAFT", "PUBLISHED", "CANCELLED"])
export const ASSIGNMENT_STATUSES = Object.freeze(["ASSIGNED", "IN_REVIEW", "APPROVED", "REJECTED", "CANCELLED"])
// 業務指示の翻訳（TRN-API-04/05）で選べる言語
export const TASK_TRANSLATION_LANGUAGES = Object.freeze(["ko", "ja", "en"])

function invalid(field) {
  throw new TypeError(`Invalid task API field: ${field}`)
}

export function taskLongId(value, field = "id") {
  if (typeof value === "number" && !Number.isSafeInteger(value)) invalid(field)
  if (typeof value !== "number" && typeof value !== "string") invalid(field)
  const text = String(value)
  if (!/^[1-9]\d{0,18}$/.test(text) || BigInt(text) > LONG_MAX) invalid(field)
  return text
}

function version(value) {
  if (value === 0 || value === "0") return value
  taskLongId(value, "version")
  // Preserve the server's safe numeric version or exact decimal string.
  return value
}

function record(value, field) {
  if (!value || typeof value !== "object" || Array.isArray(value)) invalid(field)
  return value
}

function status(value, allowed) {
  if (!allowed.includes(value)) invalid("status")
  return value
}

function integer(value, field, min = 0) {
  if (!Number.isSafeInteger(value) || value < min) invalid(field)
  return value
}

function text(value, field, max, required = false) {
  if (typeof value !== "string" || value.length > max || (required && !value.trim())) invalid(field)
  return value
}

// The backend accepts LocalDateTime, not an offset or ISO UTC instant.
// The server remains authoritative for future-date and authorization checks.
function localDateTime(value) {
  if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d{1,9})?)?$/.test(value)) invalid("dueAt")
  return value.length === 16 ? `${value}:00` : value
}

// branchFilter: only GET /assignments accepts branchId (AssignmentController). The task list does not,
// so a branchId there is rejected instead of being silently dropped or sent.
function queryParams(params, allowed, { branchFilter = false } = {}) {
  record(params, "params")
  const { page = 0, size = 20, status: filter, branchId } = params
  const result = { page: integer(page, "page"), size: integer(size, "size", 1) }
  if (result.page > 2147483647 || result.size > 100) invalid("pagination")
  if (branchId !== undefined && branchId !== "") {
    if (!branchFilter) invalid("branchId")
    // Keep the Long as a decimal string: Number conversion could round it to another branch.
    result.branchId = taskLongId(branchId, "branchId")
  }
  if (filter !== undefined && filter !== "") result.status = status(filter, allowed)
  return result
}

function taskSummary(value) {
  const row = record(value, "task")
  return {
    ...row,
    id: taskLongId(row.id),
    title: text(row.title, "title", 200, true),
    dueAt: localDateTime(row.dueAt),
    status: status(row.status, TASK_STATUSES),
    version: version(row.version),
  }
}

function taskDetail(value) {
  const result = taskSummary(value)
  if (!Object.hasOwn(result, "content")) invalid("content")
  if (result.content !== null) text(result.content, "content", 10000)
  return result
}

function assignmentSummary(value) {
  const row = record(value, "assignment")
  if (typeof row.overdue !== "boolean") invalid("overdue")
  return {
    ...row,
    id: taskLongId(row.id),
    taskId: taskLongId(row.taskId, "taskId"),
    branchId: taskLongId(row.branchId, "branchId"),
    title: text(row.title, "title", 200, true),
    dueAt: localDateTime(row.dueAt),
    status: status(row.status, ASSIGNMENT_STATUSES),
  }
}

function nullableMembershipId(value) {
  return value === null ? null : taskLongId(value, "assigneeMembershipId")
}

function assignmentDetail(value) {
  const result = assignmentSummary(value)
  if (!Object.hasOwn(result, "content")) invalid("content")
  if (result.content !== null) text(result.content, "content", 10000)
  if (typeof result.canSubmit !== "boolean") invalid("canSubmit")
  return {
    ...result,
    assigneeMembershipId: nullableMembershipId(result.assigneeMembershipId),
    // version is the assignment's own version; taskVersion is the version of the
    // task title/content and is the only version used for task translations.
    version: version(result.version),
    taskVersion: version(result.taskVersion),
  }
}

function translationLanguage(value) {
  if (!TASK_TRANSLATION_LANGUAGES.includes(value)) invalid("targetLanguage")
  return value
}

// 翻訳の応答（TRN-API-04/05）。業務の原文の version を sourceVersion として返す。
// 割当の応答は assignmentId を持ち、業務の応答は assignmentId を null にそろえる
function taskTranslation(value, withAssignment) {
  const row = record(value, "translation")
  if (typeof row.translatedTitle !== "string" || !row.translatedTitle.trim()) invalid("translatedTitle")
  const content = row.translatedContent ?? null
  if (content !== null && typeof content !== "string") invalid("translatedContent")
  return {
    taskId: taskLongId(row.taskId, "taskId"),
    assignmentId: withAssignment ? taskLongId(row.assignmentId, "assignmentId") : null,
    sourceVersion: version(row.sourceVersion),
    targetLanguage: translationLanguage(row.targetLanguage),
    translatedTitle: row.translatedTitle,
    translatedContent: content,
  }
}

function page(items, metadata, numberKey, parseItem) {
  if (!Array.isArray(items)) invalid("items")
  return {
    items: items.map(parseItem),
    page: integer(metadata[numberKey], "page"),
    size: integer(metadata.size, "size", 1),
    totalElements: integer(metadata.totalElements, "totalElements"),
    totalPages: integer(metadata.totalPages, "totalPages"),
  }
}

export function normalizeTaskPage(value) {
  const result = record(value, "task page")
  // Spring PageImpl and Spring Data's stable PagedModel use different metadata containers.
  if (Object.hasOwn(result, "page")) return page(result.content, record(result.page, "page"), "number", taskSummary)
  return page(result.content, result, "number", taskSummary)
}

export function normalizeAssignmentPage(value) {
  const result = record(value, "assignment page")
  return page(result.items, result, "page", assignmentSummary)
}

function createPayload(data) {
  record(data, "create")
  const result = { title: text(data.title, "title", 200, true), dueAt: localDateTime(data.dueAt) }
  if (data.content !== undefined) result.content = data.content === null ? null : text(data.content, "content", 10000)
  return result
}

function updatePayload(data) {
  record(data, "update")
  const result = { version: version(data.version) }
  if (data.title !== undefined) result.title = data.title === null ? null : text(data.title, "title", 200, true)
  if (data.content !== undefined) result.content = data.content === null ? null : text(data.content, "content", 10000)
  if (data.dueAt !== undefined) result.dueAt = data.dueAt === null ? null : localDateTime(data.dueAt)
  return result
}

function publishPayload(data) {
  record(data, "publish")
  if (!Array.isArray(data.branchIds) || !data.branchIds.length) invalid("branchIds")
  return { version: version(data.version), branchIds: data.branchIds.map(id => taskLongId(id, "branchIds")) }
}

function assigneePayload(data) {
  record(data, "assignee")
  if (!Object.hasOwn(data, "assigneeMembershipId")) invalid("assigneeMembershipId")
  return { version: version(data.version), assigneeMembershipId: nullableMembershipId(data.assigneeMembershipId) }
}

function tenantPath(tenantId, resource) {
  return `/tenants/${taskLongId(tenantId, "tenantId")}/${resource}`
}

function resourcePath(tenantId, resource, id) {
  return `${tenantPath(tenantId, resource)}/${taskLongId(id)}`
}

// Use only the existing protected transport. Inject it for contract tests.
export function createTaskApi(client) {
  return {
    async getTasks(tenantId, params = {}, signal) {
      return normalizeTaskPage(await client.get(tenantPath(tenantId, "tasks"), { params: queryParams(params, TASK_STATUSES), signal }))
    },
    async getTask(tenantId, taskId, signal) {
      return taskDetail(await client.get(resourcePath(tenantId, "tasks", taskId), { signal }))
    },
    async createTask(tenantId, data, signal) {
      return taskDetail(await client.post(tenantPath(tenantId, "tasks"), createPayload(data), { signal }))
    },
    async updateTask(tenantId, taskId, data, signal) {
      return taskDetail(await client.patch(resourcePath(tenantId, "tasks", taskId), updatePayload(data), { signal }))
    },
    publishTask(tenantId, taskId, data, signal) {
      return client.post(`${resourcePath(tenantId, "tasks", taskId)}/publish`, publishPayload(data), { signal })
    },
    cancelTask(tenantId, taskId, data, signal) {
      record(data, "cancel")
      return client.post(`${resourcePath(tenantId, "tasks", taskId)}/cancel`, { version: version(data.version) }, { signal })
    },
    async getAssignments(tenantId, params = {}, signal) {
      return normalizeAssignmentPage(await client.get(tenantPath(tenantId, "assignments"), { params: queryParams(params, ASSIGNMENT_STATUSES, { branchFilter: true }), signal }))
    },
    async getAssignment(tenantId, assignmentId, signal) {
      return assignmentDetail(await client.get(resourcePath(tenantId, "assignments", assignmentId), { signal }))
    },
    async translateTask(tenantId, taskId, targetLanguage, signal) {
      const path = `${resourcePath(tenantId, "tasks", taskId)}/translations`
      return taskTranslation(await client.post(path, { targetLanguage: translationLanguage(targetLanguage) }, { signal }), false)
    },
    async translateAssignment(tenantId, assignmentId, targetLanguage, signal) {
      const path = `${resourcePath(tenantId, "assignments", assignmentId)}/translations`
      return taskTranslation(await client.post(path, { targetLanguage: translationLanguage(targetLanguage) }, { signal }), true)
    },
    updateAssignee(tenantId, assignmentId, data, signal) {
      return client.patch(`${resourcePath(tenantId, "assignments", assignmentId)}/assignee`, assigneePayload(data), { signal })
    },
  }
}
