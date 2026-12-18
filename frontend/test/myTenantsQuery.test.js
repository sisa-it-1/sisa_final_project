import assert from "node:assert/strict"
import test from "node:test"
import { QueryClient, QueryObserver } from "@tanstack/react-query"
import { ApiError } from "../src/api/errors.js"
import { myTenantsQueryOptions } from "../src/features/organization/api/myTenantsQuery.js"

const company = {
  tenantId: "9007199254740993",
  membershipId: "11",
  name: "A株式会社",
  role: "HQ_ADMIN",
}

test("loads the company list through protectedApi and keeps IDs as strings", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  let complete
  const response = new Promise(resolve => { complete = resolve })
  const api = {
    get(path, { signal }) {
      assert.equal(path, "/tenants/me")
      assert.ok(signal instanceof AbortSignal)
      return response
    },
  }
  const options = myTenantsQueryOptions(api, 5)
  const observer = new QueryObserver(client, options)
  const stop = observer.subscribe(() => {})
  t.after(stop)

  assert.equal(observer.getCurrentResult().isPending, true)
  const request = observer.refetch({ cancelRefetch: false })
  complete({ items: [company] })

  assert.deepEqual((await request).data, [company])
  assert.deepEqual(client.getQueryData(options.queryKey), [company])
  assert.equal(client.getQueryData(myTenantsQueryOptions(api, 6).queryKey), undefined)
})

test("distinguishes an empty response from the loading state", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const observer = new QueryObserver(
    client,
    myTenantsQueryOptions({ get: async () => ({ items: [] }) }, 5),
  )
  const result = await observer.refetch()

  assert.equal(result.isSuccess, true)
  assert.deepEqual(result.data, [])
})

test("exposes an error and lets a manual retry recover without automatic retries", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const failure = new ApiError("network")
  let calls = 0
  const api = {
    async get() {
      calls += 1
      if (calls === 1) throw failure
      return { items: [company] }
    },
  }
  const observer = new QueryObserver(client, myTenantsQueryOptions(api, 5))

  const failed = await observer.refetch()
  assert.equal(failed.isError, true)
  assert.equal(failed.error, failure)
  assert.equal(calls, 1)

  const recovered = await observer.refetch({ cancelRefetch: false })
  assert.equal(recovered.isSuccess, true)
  assert.deepEqual(recovered.data, [company])
  assert.equal(calls, 2)
})

test("rejects a response that does not match the API contract", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const api = { get: async () => ({ items: [{ ...company, tenantId: 1 }] }) }

  await assert.rejects(
    client.fetchQuery(myTenantsQueryOptions(api, 5)),
    { name: "ApiError", kind: "invalidResponse" },
  )
})
