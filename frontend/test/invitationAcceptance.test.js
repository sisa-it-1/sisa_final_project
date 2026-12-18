import assert from "node:assert/strict"
import test from "node:test"
import { QueryClient } from "@tanstack/react-query"
import { ApiError } from "../src/api/errors.js"
import {
  acceptInvitation,
  invitationAcceptanceErrorKey,
} from "../src/features/organization/api/acceptInvitation.js"
import { myTenantsQueryOptions } from "../src/features/organization/api/myTenantsQuery.js"

const invitationToken = "a".repeat(43)
const response = {
  tenantId: "9007199254740993",
  membershipId: "42",
  branchId: "31",
  status: "ACCEPTED",
}

test("posts the token in the body once and invalidates only the invitee's tenant list", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const { signal } = new AbortController()
  const requests = []
  const api = {
    async post(...args) {
      requests.push(args)
      return response
    },
  }
  const mine = myTenantsQueryOptions(api, 5)
  const other = myTenantsQueryOptions(api, 6)
  client.setQueryData(mine.queryKey, [])
  client.setQueryData(other.queryKey, [])

  const result = await acceptInvitation({
    protectedApi: api, queryClient: client, userId: 5, token: invitationToken, signal,
  })

  assert.deepEqual(result, response)
  assert.deepEqual(requests, [["/invitations/accept", { token: invitationToken }, { signal }]])
  assert.equal(client.getQueryState(mine.queryKey).isInvalidated, true)
  assert.equal(client.getQueryState(other.queryKey).isInvalidated, false)
  assert.equal(client.getMutationCache().getAll().length, 0)
})

test("accepts a company-only invitation with a null branch ID", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const expected = { ...response, branchId: null }

  const result = await acceptInvitation({
    protectedApi: { post: async () => expected },
    queryClient: client, userId: 5, token: invitationToken,
  })

  assert.deepEqual(result, expected)
})

test("rejects invalid tokens without sending a request", async t => {
  const client = new QueryClient()
  t.after(() => client.clear())
  const api = { post: () => assert.fail("unexpected POST") }

  for (const token of [null, "", "invalid", "+".repeat(43)]) {
    await assert.rejects(
      acceptInvitation({ protectedApi: api, queryClient: client, userId: 5, token }),
      { code: "ORG_INVITATION_INVALID" },
    )
  }
})

for (const [status, code, message] of [
  [400, "ORG_INVITATION_INVALID", "invalid"],
  [403, "ORG_INVITATION_FORBIDDEN", "forbidden"],
  [409, "ORG_MEMBERSHIP_CONFLICT", "conflict"],
]) {
  test(`shows the localized ${message} error with no retry`, async t => {
    const client = new QueryClient()
    t.after(() => client.clear())
    const failure = Object.assign(new ApiError("http", { status, code }), { dispatched: true })
    let calls = 0
    const api = { post: async () => { calls += 1; throw failure } }

    await assert.rejects(acceptInvitation({
      protectedApi: api, queryClient: client, userId: 5, token: invitationToken,
    }), error => invitationAcceptanceErrorKey(error) === `organization.invitations.accept.errors.${message}`)
    assert.equal(calls, 1)
  })
}

for (const [label, post] of [
  ["network error after dispatch", async () => {
    throw Object.assign(new ApiError("network"), { dispatched: true })
  }],
  ["invalid success response", async () => ({ ...response, status: "PENDING" })],
]) {
  test(`asks the user to check the company list when the result is uncertain: ${label}`, async t => {
    const client = new QueryClient()
    t.after(() => client.clear())
    let calls = 0
    const api = { post: async () => { calls += 1; return post() } }
    const { queryKey } = myTenantsQueryOptions(api, 5)
    client.setQueryData(queryKey, [])

    await assert.rejects(acceptInvitation({
      protectedApi: api, queryClient: client, userId: 5, token: invitationToken,
    }), error => invitationAcceptanceErrorKey(error) === "organization.invitations.accept.errors.unconfirmed")
    assert.equal(calls, 1)
    assert.equal(client.getQueryState(queryKey).isInvalidated, true)
  })
}
