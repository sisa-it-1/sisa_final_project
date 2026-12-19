import assert from "node:assert/strict"
import { test } from "node:test"
import {
  DashboardResponseError,
  createDashboardApi,
  dashboardLongId,
  formatCompletionRate,
  normalizeDashboard,
} from "../src/features/dashboard/lib/dashboardApiContract.js"
import { canRetryDashboard, getDashboardErrorKey, isDashboardAccessRevoked } from "../src/features/dashboard/lib/dashboardErrors.js"
import { dashboardQueryScope } from "../src/features/dashboard/lib/dashboardQueryScope.js"

const row = overrides => ({
  branchId: 101, branchName: "東京支店", totalCount: 5, assignedCount: 1, inReviewCount: 1,
  approvedCount: 1, rejectedCount: 1, cancelledCount: 1, completionRate: 25.00, ...overrides,
})
const body = (branches = [row()]) => ({ branches })
const rejects = value => assert.throws(() => normalizeDashboard(value), DashboardResponseError)

test("dashboard request uses GET /tenants/{tenantId}/dashboard with the abort signal only", async () => {
  const calls = []
  const signal = new AbortController().signal
  const api = createDashboardApi({ get: async (...args) => { calls.push(args); return body() } })
  await api.getDashboard(7, signal)
  await api.getDashboard("9007199254740993")
  assert.equal(calls[0][0], "/tenants/7/dashboard")
  assert.deepEqual(calls[0][1], { signal })
  assert.equal(calls[1][0], "/tenants/9007199254740993/dashboard")
})

test("an invalid tenant id never reaches the transport", async () => {
  const api = createDashboardApi({ get: async () => assert.fail("Unexpected transport call") })
  for (const tenantId of [0, -1, 1.5, 2 ** 53, "abc", "01", null, undefined, "9223372036854775808"]) {
    await assert.rejects(api.getDashboard(tenantId), { name: "DashboardRequestError" })
  }
})

test("the response keeps explicit fields only and returns Long ids as strings", () => {
  const result = normalizeDashboard({
    tenantId: 1,
    branches: [row({ tenantId: 1, membershipId: 2, userId: 3 }), row({ branchId: "9007199254740993", branchName: "大阪支店" })],
  })
  assert.deepEqual(Object.keys(result), ["branches"])
  assert.deepEqual(result.branches[0], {
    branchId: "101", branchName: "東京支店", totalCount: 5, assignedCount: 1, inReviewCount: 1,
    approvedCount: 1, rejectedCount: 1, cancelledCount: 1, completionRate: 25,
  })
  assert.equal(result.branches[1].branchId, "9007199254740993")
})

test("an empty branch list is a valid answer", () => {
  assert.deepEqual(normalizeDashboard(body([])), { branches: [] })
})

test("malformed dashboard bodies are rejected", () => {
  for (const value of [null, [], "x", {}, { branches: {} }, { branches: [null] }]) rejects(value)
  rejects(body([row({ branchId: 2 ** 53 })]))
  rejects(body([row({ branchId: 0 })]))
  rejects(body([row({ branchName: "" })]))
  rejects(body([row({ branchName: "  " })]))
  rejects(body([row({ branchName: 1 })]))
  rejects(body([row({ assignedCount: -1, totalCount: 3 })]))
  rejects(body([row({ approvedCount: 1.5 })]))
  rejects(body([row({ inReviewCount: "1" })]))
  rejects(body([row({ totalCount: 6 })]))
  rejects(body([row({ completionRate: -0.01 })]))
  rejects(body([row({ completionRate: 100.01 })]))
  rejects(body([row({ completionRate: "25.00" })]))
  rejects(body([row({ completionRate: Number.NaN })]))
  rejects(body([row(), row()]))
})

test("boundary completion rates are accepted", () => {
  const zero = row({ totalCount: 1, assignedCount: 0, inReviewCount: 0, approvedCount: 0, rejectedCount: 0, cancelledCount: 1, completionRate: 0 })
  const full = row({ branchId: 102, totalCount: 2, assignedCount: 0, inReviewCount: 0, approvedCount: 2, rejectedCount: 0, cancelledCount: 0, completionRate: 100 })
  assert.equal(normalizeDashboard(body([zero, full])).branches.length, 2)
})

test("completion rate is shown with two decimals", () => {
  assert.equal(formatCompletionRate(25, "ja"), "25.00%")
  assert.equal(formatCompletionRate(66.67, "ko"), "66.67%")
  assert.equal(formatCompletionRate(0, "ko"), "0.00%")
})

test("query scope uses only the TenantRequired context and isolates user and company", () => {
  assert.deepEqual(dashboardQueryScope({ userId: 1, tenantId: 2 }), { ready: true, userId: "1", tenantId: "2", key: ["dashboard", "1", "2"] })
  assert.notDeepEqual(dashboardQueryScope({ userId: 1, tenantId: 2 }).key, dashboardQueryScope({ userId: 1, tenantId: 3 }).key)
  assert.notDeepEqual(dashboardQueryScope({ userId: 1, tenantId: 2 }).key, dashboardQueryScope({ userId: 4, tenantId: 2 }).key)
  for (const context of [undefined, null, {}, { userId: 1 }, { tenantId: 2 }, { userId: 1, tenantId: 2 ** 53 }, { userId: 0, tenantId: 2 }]) {
    const scope = dashboardQueryScope(context)
    assert.equal(scope.ready, false)
    assert.deepEqual(scope.key, ["dashboard", null, null])
  }
  assert.equal(dashboardLongId("12"), "12")
})

test("revocation, retry and error message rules", () => {
  for (const error of [{ status: 401 }, { status: 403, code: "TASK_ACCESS_DENIED" }, { status: 403, code: "ORG_MEMBERSHIP_REQUIRED" }, { status: 404, code: "ORG_NOT_FOUND" }]) {
    assert.equal(isDashboardAccessRevoked(error), true)
    assert.equal(canRetryDashboard(error), false)
  }
  for (const error of [{ status: 404 }, { status: 500 }, { kind: "network" }, new DashboardResponseError("x"), null]) {
    assert.equal(isDashboardAccessRevoked(error), false)
  }
  assert.equal(canRetryDashboard({ status: 400 }), false)
  assert.equal(canRetryDashboard({ status: 429 }), false)
  assert.equal(canRetryDashboard({ kind: "cancelled" }), false)
  assert.equal(canRetryDashboard({ status: 503 }), true)
  assert.equal(canRetryDashboard({ kind: "network" }), true)
  assert.equal(getDashboardErrorKey(new DashboardResponseError("branches")), "dashboard.errors.invalidResponse")
  assert.equal(getDashboardErrorKey({ status: 500 }), "errors.common.internalServerError")
  assert.equal(getDashboardErrorKey({ kind: "network" }), "errors.network")
})
