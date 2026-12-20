import assert from "node:assert/strict"
import { test } from "node:test"
import { ASSIGNMENT_STATUSES, TASK_STATUSES, createTaskApi, normalizeAssignmentPage, normalizeTaskPage, taskLongId } from "../src/features/task/lib/taskApiContract.js"

const dueAt = "2027-12-31T23:59:00"
const task = { id: 1, title: "Task", content: null, dueAt, status: "DRAFT", version: 0 }
const assignment = { id: 2, taskId: 1, branchId: 3, title: "Task", dueAt, status: "ASSIGNED", overdue: false }
const detail = { ...assignment, content: "Work", assigneeMembershipId: null, canSubmit: true, version: 0, taskVersion: 3 }
const metadata = { size: 20, totalElements: 1, totalPages: 1 }
const taskPage = { content: [task], number: 0, ...metadata }
const assignmentPage = { items: [assignment], page: 0, ...metadata }

function fixture(response) {
  const calls = []
  const client = Object.fromEntries(["get", "post", "patch"].map(method => [method, (...args) => {
    calls.push([method, ...args])
    return Promise.resolve(response)
  }]))
  return { api: createTaskApi(client), calls }
}

test("positive Long IDs preserve exact large decimal strings", () => {
  assert.equal(taskLongId(1), "1")
  assert.equal(taskLongId("9007199254740993"), "9007199254740993")
  assert.equal(taskLongId("9223372036854775807"), "9223372036854775807")
})

test("Long IDs reject overflow, unsafe numbers, noncanonical strings and non-IDs", () => {
  for (const value of [0, -1, 1.5, NaN, Infinity, 9007199254740992, "0", "-1", "01", "1e3", " 1", "9223372036854775808", "1/2", null, undefined, true, {}]) {
    assert.throws(() => taskLongId(value), TypeError)
  }
})

test("task PageImpl retains normalized items and all paging metadata", () => {
  assert.deepEqual(normalizeTaskPage(taskPage), { items: [{ ...task, id: "1" }], page: 0, ...metadata })
})

test("Spring stable Page metadata is supported without accepting a missing content array", () => {
  assert.deepEqual(normalizeTaskPage({ content: [task], page: { number: 0, ...metadata } }), normalizeTaskPage(taskPage))
  assert.throws(() => normalizeTaskPage({ page: { number: 0, ...metadata } }), TypeError)
})

test("assignment list uses items and page, not Spring content", () => {
  assert.deepEqual(normalizeAssignmentPage(assignmentPage), {
    items: [{ ...assignment, id: "2", taskId: "1", branchId: "3" }], page: 0, ...metadata,
  })
  assert.throws(() => normalizeAssignmentPage(taskPage), TypeError)
})

test("empty pages are distinct from malformed responses", () => {
  assert.deepEqual(normalizeTaskPage({ content: [], number: 3, size: 20, totalElements: 0, totalPages: 0 }),
    { items: [], page: 3, size: 20, totalElements: 0, totalPages: 0 })
  assert.throws(() => normalizeTaskPage({ content: [] }), TypeError)
  assert.throws(() => normalizeAssignmentPage({ ...assignmentPage, page: -1 }), TypeError)
  assert.throws(() => normalizeTaskPage({ ...taskPage, content: [{ ...task, id: 9007199254740992 }] }), TypeError)
})

test("task filters and pagination follow the protected GET contract", async () => {
  const { api, calls } = fixture(taskPage)
  const signal = new AbortController().signal
  for (const status of TASK_STATUSES) await api.getTasks("9223372036854775807", { page: 1, size: 10, status }, signal)
  assert.deepEqual(calls[0], ["get", "/tenants/9223372036854775807/tasks", { params: { page: 1, size: 10, status: "DRAFT" }, signal }])
  await api.getTasks(1, {}, signal)
  assert.deepEqual(calls.at(-1)[2].params, { page: 0, size: 20 })
  await assert.rejects(api.getTasks(1, { status: "ASSIGNED" }), TypeError)
  await assert.rejects(api.getTasks(1, { page: -1 }), TypeError)
  assert.equal(calls.length, 4)
})

test("assignment filters accept the five backend enum values and reject legacy values", async () => {
  const { api, calls } = fixture(assignmentPage)
  assert.deepEqual(ASSIGNMENT_STATUSES, ["ASSIGNED", "IN_REVIEW", "APPROVED", "REJECTED", "CANCELLED"])
  for (const status of ASSIGNMENT_STATUSES) await api.getAssignments(1, { status })
  for (const status of ["PENDING", "IN_PROGRESS", "COMPLETED"]) await assert.rejects(api.getAssignments(1, { status }), TypeError)
  assert.deepEqual(calls.map(call => call[2].params.status), ASSIGNMENT_STATUSES)
})

test("task create and update send LocalDateTime and exact version zero", async () => {
  const { api, calls } = fixture(task)
  const signal = new AbortController().signal
  assert.equal((await api.createTask(1, { title: "Task", dueAt: dueAt.slice(0, 16), content: "" }, signal)).id, "1")
  await api.updateTask(1, 2, { version: 0, title: "Updated", dueAt }, signal)
  assert.deepEqual(calls, [
    ["post", "/tenants/1/tasks", { title: "Task", dueAt, content: "" }, { signal }],
    ["patch", "/tenants/1/tasks/2", { version: 0, title: "Updated", dueAt }, { signal }],
  ])
  await assert.rejects(api.createTask(1, { title: "Task", dueAt: dueAt + "Z" }), TypeError)
  await assert.rejects(api.updateTask(1, 2, { version: -1 }), TypeError)
  assert.equal(calls.length, 2)
})

test("publish preserves exact branch IDs and rejects malformed IDs before transport", async () => {
  const { api, calls } = fixture({ taskId: 1, status: "PUBLISHED", version: 1, assignmentIds: [2] })
  await api.publishTask(1, 2, { version: 0, branchIds: [3, "9223372036854775807"] })
  assert.deepEqual(calls[0], ["post", "/tenants/1/tasks/2/publish", { version: 0, branchIds: ["3", "9223372036854775807"] }, { signal: undefined }])
  assert.throws(() => api.publishTask(1, 2, { version: 0, branchIds: [] }), TypeError)
  assert.throws(() => api.publishTask(1, 2, { version: 0, branchIds: ["9223372036854775808"] }), TypeError)
  assert.equal(calls.length, 1)
})

test("cancel sends only the required optimistic version", async () => {
  const { api, calls } = fixture({ id: 2, status: "CANCELLED", version: 1 })
  await api.cancelTask(1, 2, { version: 0 })
  assert.deepEqual(calls[0], ["post", "/tenants/1/tasks/2/cancel", { version: 0 }, { signal: undefined }])
  assert.throws(() => api.cancelTask(1, 2, {}), TypeError)
})

test("assignee assignment and explicit removal are distinct from an omitted ID", async () => {
  const { api, calls } = fixture({ id: 2, status: "ASSIGNED", version: 1 })
  await api.updateAssignee(1, 2, { version: 0, assigneeMembershipId: "9223372036854775807" })
  await api.updateAssignee(1, 2, { version: 1, assigneeMembershipId: null })
  assert.deepEqual(calls.map(call => call.slice(0, 3)), [
    ["patch", "/tenants/1/assignments/2/assignee", { version: 0, assigneeMembershipId: "9223372036854775807" }],
    ["patch", "/tenants/1/assignments/2/assignee", { version: 1, assigneeMembershipId: null }],
  ])
  assert.throws(() => api.updateAssignee(1, 2, { version: 1 }), TypeError)
  assert.equal(calls.length, 2)
})

test("assignment detail retains display and capability fields; partial responses are not details", async () => {
  const { api } = fixture(detail)
  assert.deepEqual(await api.getAssignment(1, 2), { ...detail, id: "2", taskId: "1", branchId: "3" })
  const partial = fixture({ id: 2, taskId: 1, branchId: 3, assigneeMembershipId: null, version: 1, status: "ASSIGNED" })
  await assert.rejects(partial.api.getAssignment(1, 2), TypeError)
})

test("assignment detail keeps its own version and the task version separately", async () => {
  const { api } = fixture({ ...detail, version: 7, taskVersion: "9007199254740993" })
  const result = await api.getAssignment(1, 2)
  assert.equal(result.version, 7)
  assert.equal(result.taskVersion, "9007199254740993")
  for (const taskVersion of [undefined, null, -1, 1.5, "01"]) {
    await assert.rejects(fixture({ ...detail, taskVersion }).api.getAssignment(1, 2), TypeError)
  }
})

test("invalid tenant and route IDs never reach the protected transport", async () => {
  const { api, calls } = fixture(task)
  await assert.rejects(api.getTask("9223372036854775808", 1), TypeError)
  await assert.rejects(api.getTask(1, "1/2"), TypeError)
  await assert.rejects(api.getAssignment(1, 9007199254740992), TypeError)
  assert.equal(calls.length, 0)
})

test("task tenant scope does not convert unsafe numeric tenant IDs into valid strings", async () => {
  const { taskQueryScope } = await import("../src/features/task/lib/taskQueryScope.js")
  assert.equal(taskQueryScope({ userId: 1, tenantId: 9007199254740992 }).ready, false)
  assert.equal(taskQueryScope({ userId: 1, tenantId: "9223372036854775808" }).ready, false)
  assert.equal(taskQueryScope({ userId: 1, tenantId: "9223372036854775807" }).tenantId, "9223372036854775807")
})
