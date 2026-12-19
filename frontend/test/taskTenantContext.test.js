import assert from "node:assert/strict"
import { readFileSync } from "node:fs"
import { test } from "node:test"
import { taskQueryScope } from "../src/features/task/lib/taskQueryScope.js"

test("task queries require both an authenticated user and selected tenant", () => {
  for (const context of [undefined, null, {}, { userId: 1 }, { tenantId: "7" }, { userId: 1, tenantId: null }]) {
    const scope = taskQueryScope(context)
    assert.equal(scope.ready, false)
    assert.equal(scope.tenantId, null)
    assert.equal(scope.tasksKey[2], null)
    assert.equal(scope.assignmentsKey[2], null)
  }
})

test("task and assignment query keys distinguish users and tenants", () => {
  const a = taskQueryScope({ userId: 1, tenantId: "7" })
  const b = taskQueryScope({ userId: 1, tenantId: "8" })
  const c = taskQueryScope({ userId: 2, tenantId: "7" })
  assert.equal(a.ready, true)
  assert.deepEqual(a.tasksKey, ["tasks", 1, "7"])
  assert.deepEqual(a.assignmentsKey, ["assignments", 1, "7"])
  for (const other of [b, c]) {
    assert.notDeepEqual(a.tasksKey, other.tasksKey)
    assert.notDeepEqual(a.assignmentsKey, other.assignmentsKey)
  }
  assert.notDeepEqual(a.tasksKey, a.assignmentsKey)
})

test("all five task routes share a TenantRequired outlet", () => {
  const router = readFileSync(new URL("../src/app/router/router.jsx", import.meta.url), "utf8")
  assert.match(router, /Component: TenantRequired,\s*children: \[\s*\{ path: "tasks", Component: TaskListPage \},\s*\{ path: "tasks\/new", Component: TaskCreatePage \},\s*\{ path: "tasks\/:taskId", Component: TaskDetailPage \},\s*\{ path: "assignments", Component: AssignmentListPage \},\s*\{ path: "assignments\/:assignmentId", Component: AssignmentDetailPage \},\s*\]/)
})

test("task pages consume the selected tenant outlet and never select one from URLs or tenant lists", () => {
  for (const name of ["TaskListPage", "TaskCreatePage", "TaskDetailPage", "AssignmentListPage", "AssignmentDetailPage"]) {
    const page = readFileSync(new URL(`../src/features/task/pages/${name}.jsx`, import.meta.url), "utf8")
    assert.match(page, /const context = useOutletContext\(\)/)
    assert.doesNotMatch(page, /useSearchParams|\/tenants\/me|[?&]tenantId=|setTenantId/)
  }
})
