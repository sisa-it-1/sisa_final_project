import assert from "node:assert/strict"
import { test } from "node:test"
import {
  currentTenantOptions, invitationListOptions, issueInvitation, membershipEditorOptions,
  membershipListOptions, revokeInvitation, updateBranchMembership, updateMembership,
} from "../src/features/organization/api/organizationQueries.js"

const company = { userId: 7, tenantId: "10" }
const member = { id: "42", userId: "43", displayName: "Test", role: "MEMBER", status: "ACTIVE", branches: [] }
const invitation = { id: "51", email: "staff@example.test", status: "PENDING", expired: false, expiresAt: "2027-01-01T00:00:00Z" }
const page = (items, number = 0, totalPages = 1) => ({
  items, page: number, size: 20, totalPages, totalElements: items.length,
})

test("current company query rejects a mismatched tenant before displaying it", async () => {
  const signal = new AbortController().signal
  const api = { async get(path, config) {
    assert.equal(path, "/tenants/current")
    assert.deepEqual(config, { signal })
    return { id: "11", name: "Other", status: "ACTIVE" }
  } }
  const options = currentTenantOptions(api, company)
  assert.deepEqual(options.queryKey, ["organization", "currentTenant", 7, "10"])
  await assert.rejects(options.queryFn({ signal }), { kind: "invalidResponse" })
})

test("employee filters reach the server and caches remain company scoped", async () => {
  const filters = { branchId: "14", status: "INACTIVE", page: 1 }
  const signal = new AbortController().signal
  const api = { async get(path, config) {
    assert.equal(path, "/memberships")
    assert.deepEqual(config, { params: filters, signal })
    return page([member], 1, 2)
  } }
  const result = membershipListOptions(api, company, filters)
  assert.notDeepEqual(result.queryKey, membershipListOptions(api, { ...company, tenantId: "99" }, filters).queryKey)
  assert.equal((await result.queryFn({ signal })).items[0].id, member.id)
})

test("membership editor finds the record in authorized pages and uses the two update routes", async () => {
  const requests = []
  const api = {
    async get(path, { params }) { requests.push([path, params]); return page(params.page === 1 ? [member] : [], params.page, 2) },
    async patch(...args) { requests.push(args) },
    async put(...args) { requests.push(args) },
  }
  const edit = membershipEditorOptions(api, company, { membershipId: "42", branchId: "14", enabled: true })
  assert.deepEqual(await edit.queryFn({}), member)
  const companyRole = { role: "MEMBER", status: "ACTIVE" }
  const branchRole = { role: "STAFF", status: "INACTIVE" }
  await updateMembership(api, "42", companyRole)
  await updateBranchMembership(api, "42", "14", branchRole)
  assert.deepEqual(requests, [
    ["/memberships", { branchId: "14", status: "ACTIVE", page: 0, size: 100 }],
    ["/memberships", { branchId: "14", status: "ACTIVE", page: 1, size: 100 }],
    ["/memberships/42", companyRole], ["/memberships/42/branches/14", branchRole],
  ])
})

test("invitation filtering omits token data and revoke sends an empty JSON body", async () => {
  const filters = { branchId: "14", status: "PENDING", page: 0 }
  const api = {
    async get(path, { params }) {
      assert.equal(path, "/invitations")
      assert.deepEqual(params, filters)
      return page([{ ...invitation, inviteUrl: "unused", tokenHash: "unused" }])
    },
    async post(path, body) {
      assert.equal(path, "/invitations/51/revoke")
      assert.deepEqual(body, {})
      return { ...invitation, status: "REVOKED" }
    },
  }
  assert.deepEqual((await invitationListOptions(api, company, filters).queryFn({})).items, [invitation])
  assert.equal((await revokeInvitation(api, "51")).status, "REVOKED")
})

test("issue rejects external invite links as an unconfirmed mutation response", async () => {
  const payload = { email: invitation.email, tenantRole: "MEMBER", branchId: "14", branchRole: "STAFF" }
  const api = { async post(path, body) {
    assert.equal(path, "/invitations")
    assert.deepEqual(body, payload)
    return { ...invitation, inviteUrl: "https://example.test/invite#token=invalid" }
  } }
  await assert.rejects(issueInvitation(api, payload), { kind: "invalidResponse", dispatched: true })
})
