import assert from "node:assert/strict"
import test from "node:test"
import { MutationObserver, QueryClient } from "@tanstack/react-query"
import { ApiError } from "../src/api/errors.js"
import {
  branchDetailsQueryOptions,
  createBranchMutationOptions,
  updateBranchMutationOptions,
} from "../src/features/organization/api/branchApi.js"
import { branchListQueryOptions } from "../src/features/organization/api/branchListQuery.js"

const company = { userId: 5, tenantId: "101" }
const branch = { id: "201", name: "新宿店", address: "東京都新宿区", status: "ACTIVE" }
const details = { ...company, branchId: branch.id }

test("loads branch details using only the branch ID in the request path", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const api = {
    async get(path, options) {
      assert.equal(path, "/branches/201")
      assert.deepEqual(Object.keys(options), ["signal"])
      assert.ok(options.signal instanceof AbortSignal)
      return branch
    },
  }
  const query = branchDetailsQueryOptions(api, details)

  assert.deepEqual(await client.fetchQuery(query), branch)
  assert.equal(client.getQueryData(branchDetailsQueryOptions(api, {
    ...details, tenantId: "102",
  }).queryKey), undefined)
  assert.equal(branchDetailsQueryOptions(api, { ...details, tenantId: null }).enabled, false)
})

test("rejects an invalid ID before making a request and rejects a mismatched response ID", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const invalid = branchDetailsQueryOptions({ get: () => assert.fail("unexpected GET") }, {
    ...details, branchId: "not-an-id",
  })
  assert.equal(invalid.enabled, false)
  await assert.rejects(client.fetchQuery(invalid), { kind: "validation" })

  const mismatched = branchDetailsQueryOptions({ get: async () => ({ ...branch, id: "202" }) }, details)
  await assert.rejects(client.fetchQuery(mismatched), { kind: "invalidResponse" })
})

test("creates a branch and invalidates all list pages for the selected company", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const api = {
    async post(path, body) {
      assert.equal(path, "/branches")
      assert.deepEqual(body, { name: branch.name, address: branch.address })
      return branch
    },
  }
  const listKeys = [
    branchListQueryOptions(api, company).queryKey,
    branchListQueryOptions(api, { ...company, page: 1 }).queryKey,
  ]
  const foreignKey = branchListQueryOptions(api, { ...company, tenantId: "102" }).queryKey
  for (const key of [...listKeys, foreignKey]) client.setQueryData(key, { items: [] })

  const mutation = new MutationObserver(client, createBranchMutationOptions(api, client, company))
  assert.deepEqual(await mutation.mutate(branch), branch)
  for (const key of listKeys) assert.equal(client.getQueryState(key).isInvalidated, true)
  assert.equal(client.getQueryState(foreignKey).isInvalidated, false)
  assert.deepEqual(client.getQueryData(branchDetailsQueryOptions(api, details).queryKey), branch)
})

test("preserves omitted, null and replacement addresses as distinct PATCH requests", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const requests = []
  const api = {
    async patch(path, body) {
      assert.equal(path, "/branches/201")
      requests.push(body)
      const address = Object.hasOwn(body, "address") ? body.address : branch.address
      return { ...branch, name: body.name, address }
    },
  }
  const mutation = new MutationObserver(client, updateBranchMutationOptions(api, client, details))
  const name = "新宿本店"

  assert.equal((await mutation.mutate({ name })).address, branch.address)
  assert.equal((await mutation.mutate({ name, address: null })).address, null)
  assert.equal((await mutation.mutate({ name, address: "新住所" })).address, "新住所")
  assert.deepEqual(requests, [{ name }, { name, address: null }, { name, address: "新住所" }])
})

test("does not retry duplicate errors or overwrite cache on failed mutations", async t => {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: 2 } } })
  t.after(() => client.clear())
  const duplicate = new ApiError("http", { status: 409, code: "ORG_BRANCH_CONFLICT" })
  let calls = 0
  const api = {
    async patch() {
      calls += 1
      throw duplicate
    },
  }
  const key = branchDetailsQueryOptions(api, details).queryKey
  client.setQueryData(key, branch)
  const mutation = new MutationObserver(client, updateBranchMutationOptions(api, client, details))

  await assert.rejects(mutation.mutate({ name: "渋谷店" }), error => error === duplicate)
  assert.equal(calls, 1)
  assert.deepEqual(client.getQueryData(key), branch)
})

test("treats an invalid response after creating a branch as already dispatched", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const malformed = { post: async () => ({ ...branch, id: 201 }) }
  const mutation = new MutationObserver(client, createBranchMutationOptions(malformed, client, company))

  await assert.rejects(mutation.mutate({ name: branch.name }), {
    kind: "invalidResponse",
    dispatched: true,
  })
})
