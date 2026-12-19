import assert from "node:assert/strict"
import { readFileSync } from "node:fs"
import { test } from "node:test"
import { createTaskApi } from "../src/features/task/lib/taskApiContract.js"
import { INITIAL_TASK_LIST, selectTaskStatus, taskListParams, taskPageNavigation } from "../src/features/task/lib/taskListState.js"
import { canRetryTaskRead, getTaskErrorKey } from "../src/features/task/lib/taskErrors.js"
import { createTaskCreationFlow } from "../src/features/task/lib/taskCreationFlow.js"
import { createTaskWriteFlow } from "../src/features/task/lib/taskWriteFlow.js"

const task = { id: 1, title: "Task", dueAt: "2027-12-31T23:59:00", status: "DRAFT", version: 0 }
const assignment = { id: 2, taskId: 1, branchId: 3, title: "Task", dueAt: task.dueAt, status: "ASSIGNED", overdue: false }
const page = (number, totalPages, totalElements) => ({ page: number, size: 20, totalPages, totalElements, items: [] })

function deferred() {
  let resolve
  const promise = new Promise(res => { resolve = res })
  return { promise, resolve }
}
const unexpected = () => assert.fail("Unexpected call")

test("changing the task or assignment status resets page to zero but same status keeps the page", () => {
  assert.deepEqual(selectTaskStatus({ status: "DRAFT", page: 3 }, "PUBLISHED"), { status: "PUBLISHED", page: 0 })
  assert.deepEqual(selectTaskStatus({ status: "ASSIGNED", page: 4 }, ""), INITIAL_TASK_LIST)
  const same = { status: "ASSIGNED", page: 4 }
  assert.equal(selectTaskStatus(same, "ASSIGNED"), same)
})

test("list params keep zero-based page, fixed size 20 and optional selected status", () => {
  assert.deepEqual(taskListParams(INITIAL_TASK_LIST), { page: 0, size: 20 })
  assert.deepEqual(taskListParams({ status: "REJECTED", page: 2 }), { page: 2, size: 20, status: "REJECTED" })
})

test("first page of 21 records can navigate to page 1", () => {
  const nav = taskPageNavigation(page(0, 2, 21), 0)
  assert.equal(nav.previous, null)
  assert.equal(nav.next, 1)
  assert.equal(nav.displayPage, 1)
  assert.equal(nav.totalElements, 21)
})

test("last page exposes previous and never a next page", () => {
  const nav = taskPageNavigation(page(2, 3, 41), 2)
  assert.equal(nav.previous, 1)
  assert.equal(nav.next, null)
  assert.equal(nav.displayPage, 3)
})

test("empty first page uses zero total pages rather than an invalid page number", () => {
  const nav = taskPageNavigation(page(0, 0, 0), 0)
  assert.equal(nav.displayPage, 0)
  assert.equal(nav.outOfRange, false)
  assert.equal(nav.previous, null)
  assert.equal(nav.next, null)
})

test("a deleted last page has a direct recovery page and never advances", () => {
  const nav = taskPageNavigation(page(4, 2, 21), 4)
  assert.equal(nav.outOfRange, true)
  assert.equal(nav.recovery, 1)
  assert.equal(nav.previous, 1)
  assert.equal(nav.next, null)
  assert.equal(taskPageNavigation(page(4, 0, 0), 4).recovery, 0)
})

test("a mismatched or absent page response does not render old page items", () => {
  assert.equal(taskPageNavigation(page(0, 2, 21), 1), null)
  assert.equal(taskPageNavigation(undefined, 0), null)
})

test("both GET endpoints transmit the requested second page and selected filter", async () => {
  const calls = []
  const api = createTaskApi({ get(path, options) {
    calls.push([path, options])
    return path.endsWith("/tasks")
      ? Promise.resolve({ content: [task], number: 1, size: 20, totalElements: 21, totalPages: 2 })
      : Promise.resolve({ items: [assignment], page: 1, size: 20, totalElements: 21, totalPages: 2 })
  } })
  const tasks = await api.getTasks("1", taskListParams({ status: "DRAFT", page: 1 }))
  const assignments = await api.getAssignments("1", taskListParams({ status: "ASSIGNED", page: 1 }))
  assert.equal(tasks.items.length, 1)
  assert.equal(assignments.items.length, 1)
  assert.deepEqual(calls.map(call => [call[0], call[1].params]), [
    ["/tenants/1/tasks", { page: 1, size: 20, status: "DRAFT" }],
    ["/tenants/1/assignments", { page: 1, size: 20, status: "ASSIGNED" }],
  ])
})

test("page number outside Java int and size over backend assignment maximum never reach transport", async () => {
  const api = createTaskApi({ get: unexpected })
  await assert.rejects(api.getTasks("1", { page: 2147483648 }), TypeError)
  await assert.rejects(api.getAssignments("1", { size: 101 }), TypeError)
})

test("4xx and cancelled reads are never automatically offered another request", () => {
  for (const status of [400, 401, 403, 404, 409, 422, 429]) assert.equal(canRetryTaskRead({ status }), false)
  assert.equal(canRetryTaskRead({ kind: "cancelled" }), false)
  for (const error of [{ status: 503 }, { status: 500 }, { kind: "timeout" }, { kind: "network" }]) {
    assert.equal(canRetryTaskRead(error), true)
  }
})

test("task error keys identify backend conditions and never disclose server messages", () => {
  assert.equal(getTaskErrorKey({ code: "TASK_VERSION_CONFLICT", status: 409 }), "task.errors.versionConflict")
  assert.equal(getTaskErrorKey({ code: "TASK_INVALID_BRANCH", status: 400 }), "task.errors.invalidBranch")
  assert.equal(getTaskErrorKey({ code: "TASK_ACCESS_DENIED", status: 403 }), "task.errors.forbidden")
  assert.equal(getTaskErrorKey({ status: 401 }), "errors.security.unauthorized")
  assert.equal(getTaskErrorKey({ status: 404 }), "errors.common.resourceNotFound")
  assert.equal(getTaskErrorKey({ status: 429 }), "errors.common.tooManyRequests")
  assert.equal(getTaskErrorKey({ status: 503 }), "errors.common.serviceUnavailable")
  assert.equal(getTaskErrorKey({ code: "__proto__", message: "private data" }), "errors.unknown")
})

test("task write flow records only a localized error key, not the raw response", async () => {
  const flow = createTaskWriteFlow({ id: "1", version: 0 })
  await flow.submit(async () => { throw { status: 400, code: "TASK_INVALID_DUE_AT", message: "private response" } }, unexpected)
  assert.equal(flow.getSnapshot().errorKey, "task.errors.invalidDueAt")
  assert.doesNotMatch(JSON.stringify(flow.getSnapshot()), /private response/)
  assert.equal(flow.getSnapshot().phase, "ready")
})

test("creation single-flight prevents a second POST before first response and after success", async () => {
  const f = createTaskCreationFlow()
  const wait = deferred()
  let navigations = 0
  const pending = f.submit(() => wait.promise, result => { assert.equal(result.id,"1"); navigations++ })
  assert.equal(await f.submit(unexpected, unexpected), false)
  wait.resolve({ id: "1" })
  assert.equal(await pending, true)
  assert.equal(f.getSnapshot().phase, "created")
  assert.equal(await f.submit(unexpected, unexpected), false)
  assert.equal(navigations, 1)
})

test("a confirmed invalid create can be corrected without resending automatically", async () => {
  const f = createTaskCreationFlow()
  await f.submit(async () => { throw { status: 400, code: "TASK_INVALID_TITLE" } }, unexpected)
  assert.equal(f.getSnapshot().phase, "ready")
  assert.equal(f.getSnapshot().errorKey, "task.errors.invalidTitle")
  assert.equal(await f.submit(async () => ({ id: "1" }), () => {}), true)
})

test("a lost or malformed creation response blocks duplicate creation", async () => {
  for (const error of [{ kind: "network" }, { status: 503 }, new TypeError("malformed response")]) {
    const f = createTaskCreationFlow()
    await f.submit(async () => { throw error }, unexpected)
    assert.equal(f.getSnapshot().phase, "uncertain")
    assert.equal(await f.submit(unexpected, unexpected), false)
  }
})

test("denied creation remains blocked", async () => {
  const f = createTaskCreationFlow()
  await f.submit(async () => { throw { status: 403 } }, unexpected)
  assert.equal(f.getSnapshot().phase, "denied")
  assert.equal(await f.submit(unexpected, unexpected), false)
})

test("creation completion after tenant switch does not navigate the new context", async () => {
  const f = createTaskCreationFlow()
  const wait = deferred()
  const pending = f.submit(() => wait.promise, unexpected)
  f.deactivate()
  wait.resolve({ id: "1" })
  assert.equal(await pending, false)
})

test("navigation failure after a successful create stays committed", async () => {
  const f = createTaskCreationFlow()
  assert.equal(await f.submit(async () => ({ id: "1" }), () => { throw new Error("navigation") }), false)
  assert.equal(f.getSnapshot().phase, "created")
  assert.equal(await f.submit(unexpected, unexpected), false)
})

test("both lists wire page and status into scoped query keys and share safe pagination", () => {
  for (const name of ["TaskListPage", "AssignmentListPage"]) {
    const source = readFileSync(new URL(`../src/features/task/pages/${name}.jsx`, import.meta.url), "utf8")
    assert.match(source, /taskListParams\(list\)/)
    assert.match(source, /selectTaskStatus\(current, event\.target\.value\)/)
    assert.match(source, /<TaskPagination navigation=\{navigation\}/)
    assert.match(source, /<TaskQueryState query=/)
    assert.match(source, /!navigation\.outOfRange/)
  }
  for (const [name,key] of [["useTaskQueries","tasksKey"],["useAssignmentQueries","assignmentsKey"]]) {
    const source = readFileSync(new URL(`../src/features/task/hooks/${name}.js`, import.meta.url), "utf8")
    assert.ok(source.includes(`queryKey: [...${key}, "list", params]`))
    assert.match(source, /"list", params\],\s*enabled: ready,\s*retry: false/)
  }
})

test("both language dictionaries contain matching task navigation, paging, error and write keys", () => {
  const read = lang => JSON.parse(readFileSync(new URL(`../src/i18n/locales/${lang}/common.json`, import.meta.url), "utf8")).task
  const ja = read("ja"), ko = read("ko")
  const flatten = (obj, base = "") => Object.entries(obj).flatMap(([key, value]) =>
    typeof value === "object" ? flatten(value, base + key + ".") : [base + key]).sort()
  assert.deepEqual(flatten(ja), flatten(ko))
  for (const key of ["menu", "assignmentMenu", "pagination.recover", "errors.invalidDueAt", "write.reload", "creation.uncertain"]) {
    assert.ok(flatten(ja).includes(key))
  }
  const router = readFileSync(new URL("../src/app/router/router.jsx", import.meta.url), "utf8")
  assert.match(router, /to: "\/tasks", labelKey: "task\.menu"/)
  assert.match(router, /to: "\/assignments", labelKey: "task\.assignmentMenu"/)
})
