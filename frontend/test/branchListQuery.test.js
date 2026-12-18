import assert from "node:assert/strict"
import test from "node:test"
import { QueryClient, QueryObserver } from "@tanstack/react-query"
import { ApiError } from "../src/api/errors.js"
import { branchListQueryOptions } from "../src/features/organization/api/branchListQuery.js"

const context = { userId: 5, tenantId: "101" }
const first = { id: "201", name: "新宿店", address: "東京都新宿区", status: "ACTIVE" }
const second = { id: "202", name: "渋谷店", address: null, status: "ACTIVE" }

test("requests the first page with O06 defaults and forwards the cancellation signal", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const expected = { items: [first], page: 0, size: 20, totalElements: 1, totalPages: 1 }
  const api = {
    async get(path, { params, signal }) {
      assert.equal(path, "/branches")
      assert.deepEqual(params, { page: 0, size: 20, status: "ACTIVE" })
      assert.ok(signal instanceof AbortSignal)
      return expected
    },
  }

  assert.deepEqual(await client.fetchQuery(branchListQueryOptions(api, context)), expected)
})

test("requests the next page and isolates cached pages by company, user and status", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const requests = []
  const api = {
    async get(_path, { params }) {
      requests.push(params)
      return {
        items: [params.page === 0 ? first : second],
        page: params.page, size: params.size, totalElements: 2, totalPages: 2,
      }
    },
  }
  const firstPage = branchListQueryOptions(api, { ...context, size: 1 })
  const nextPage = branchListQueryOptions(api, { ...context, page: 1, size: 1 })
  await client.fetchQuery(firstPage)
  const result = await client.fetchQuery(nextPage)

  assert.deepEqual(requests, [
    { page: 0, size: 1, status: "ACTIVE" },
    { page: 1, size: 1, status: "ACTIVE" },
  ])
  assert.deepEqual(result.items, [second])
  assert.equal(result.totalElements, 2)
  assert.equal(result.totalPages, 2)
  assert.deepEqual(client.getQueryData(firstPage.queryKey).items, [first])
  for (const change of [{ tenantId: "102" }, { userId: 6 }, { status: "INACTIVE" }]) {
    const changed = branchListQueryOptions(api, { ...context, size: 1, ...change })
    assert.equal(client.getQueryData(changed.queryKey), undefined)
  }
  assert.equal(branchListQueryOptions(api, { ...context, tenantId: null }).enabled, false)
})

test("preserves a successful empty page and its zero counts", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const expected = { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }
  const api = { get: async () => expected }

  assert.deepEqual(await client.fetchQuery(branchListQueryOptions(api, context)), expected)
})

test("exposes an error once and recovers on manual retry", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const error = new ApiError("network")
  let attempts = 0
  const api = {
    async get() {
      attempts += 1
      if (attempts === 1) throw error
      return { items: [first], page: 0, size: 20, totalElements: 1, totalPages: 1 }
    },
  }
  const observer = new QueryObserver(client, branchListQueryOptions(api, context))
  const failed = await observer.refetch()

  assert.equal(failed.isError, true)
  assert.equal(failed.error, error)
  assert.equal(attempts, 1)

  const retried = await observer.refetch({ cancelRefetch: false })
  assert.equal(retried.isSuccess, true)
  assert.deepEqual(retried.data.items, [first])
  assert.equal(attempts, 2)
})

test("rejects an invalid page response instead of treating it as an empty page", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const api = { get: async () => ({ items: [], totalElements: 0 }) }

  await assert.rejects(
    client.fetchQuery(branchListQueryOptions(api, context)),
    { name: "ApiError", kind: "invalidResponse" },
  )
})
