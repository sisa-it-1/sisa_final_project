import assert from "node:assert/strict"
import test from "node:test"
import { MutationObserver, QueryClient } from "@tanstack/react-query"
import { ApiError } from "../src/api/errors.js"
import {
  createTenantMutationOptions,
  isTenantCreationUnconfirmed,
} from "../src/features/organization/api/createTenantMutation.js"
import { myTenantsQueryOptions } from "../src/features/organization/api/myTenantsQuery.js"

const newTenant = {
  id: "9007199254740993",
  name: "A株式会社",
  status: "ACTIVE",
}

test("posts only the company name and invalidates only the current user's company list", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const requests = []
  const api = {
    async post(path, body) {
      requests.push([path, body])
      return newTenant
    },
    async get() {
      return { items: [{ tenantId: newTenant.id, membershipId: "42", name: newTenant.name, role: "HQ_ADMIN" }] }
    },
  }
  const mine = myTenantsQueryOptions(api, 5)
  const other = myTenantsQueryOptions(api, 6)
  client.setQueryData(mine.queryKey, [])
  client.setQueryData(other.queryKey, [])
  const mutation = new MutationObserver(client, createTenantMutationOptions(api, client, 5))

  assert.deepEqual(await mutation.mutate({ name: newTenant.name }), newTenant)
  assert.deepEqual(requests, [["/tenants", { name: newTenant.name }]])
  assert.equal(client.getQueryState(mine.queryKey).isInvalidated, true)
  assert.equal(client.getQueryState(other.queryKey).isInvalidated, false)
  assert.equal((await client.fetchQuery(mine))[0].tenantId, newTenant.id)
})

test("returns a known denial without automatically retrying the POST", async t => {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: 2 } } })
  t.after(() => client.clear())
  const denial = new ApiError("forbidden", { status: 403, code: "ORG_FORBIDDEN" })
  denial.dispatched = true
  let attempts = 0
  const api = {
    async post() {
      attempts += 1
      throw denial
    },
  }
  const mutation = new MutationObserver(client, createTenantMutationOptions(api, client, 5))

  await assert.rejects(mutation.mutate({ name: newTenant.name }), error => error === denial)
  assert.equal(attempts, 1)
  assert.equal(isTenantCreationUnconfirmed(denial), false)
})

test("treats an invalid success response as an unconfirmed registration", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const api = { post: async () => ({ ...newTenant, id: 42 }) }
  const mutation = new MutationObserver(client, createTenantMutationOptions(api, client, 5))

  await assert.rejects(mutation.mutate({ name: newTenant.name }), error => {
    assert.equal(error.kind, "invalidResponse")
    return isTenantCreationUnconfirmed(error)
  })
})

test("distinguishes failures after dispatch from failure before sending the request", () => {
  const afterDispatch = Object.assign(new ApiError("network"), { dispatched: true })
  const beforeDispatch = Object.assign(new ApiError("network"), { dispatched: false })

  assert.equal(isTenantCreationUnconfirmed(afterDispatch), true)
  assert.equal(isTenantCreationUnconfirmed(beforeDispatch), false)
  assert.equal(isTenantCreationUnconfirmed({ dispatched: true, status: 503 }), true)
})
