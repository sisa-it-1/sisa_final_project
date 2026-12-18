import assert from "node:assert/strict"
import { setTimeout } from "node:timers/promises"

function loopbackAddress(address) {
  assert.match(address ?? "", /^127\.0\.0\.1:[1-9][0-9]{0,4}$/, "Expected an isolated loopback service address")
  const url = new URL(`http://${address}`)
  assert.ok(!["28080", "28081", "28025", "5174"].includes(url.port), "Use isolated dynamic ports")
  return url.origin
}

const base = loopbackAddress(process.argv[2])
const mail = loopbackAddress(process.argv[3])
const runId = crypto.randomUUID().slice(0, 8)
const password = `Disposable-O10!${crypto.randomUUID()}`
const emailFor = role => `${role}-${runId}@example.test`
const covered = new Set()
const organizationRoute = /^\/(?:tenants|branches|memberships|invitations)(?:[\/?]|$)/
const session = () => ({ cookies: new Map(), token: null })
const anonymous = session()

async function request(client, method, path, { body, expected = 200, code, csrf = method !== "GET" } = {}) {
  const headers = {}
  if (csrf) {
    const proof = await request(client, "GET", "/auth/csrf")
    headers[proof.headerName] = proof.token
  }
  if (client.cookies.size) headers.Cookie = [...client.cookies].map(([key, value]) => `${key}=${value}`).join("; ")
  if (client.token) headers.Authorization = `Bearer ${client.token}`
  if (body !== undefined) headers["Content-Type"] = "application/json"
  const response = await fetch(`${base}/api${path}`, {
    method, headers, ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  })
  for (const cookie of response.headers.getSetCookie()) {
    const item = cookie.split(";", 1)[0]
    const separator = item.indexOf("=")
    client.cookies.set(item.slice(0, separator), item.slice(separator + 1))
  }
  const result = response.status === 204 ? null : await response.json()
  assert.equal(response.status, expected, `${method} ${path.split("?")[0]} code=${result?.code ?? "none"}`)
  if (code) assert.equal(result?.code, code)
  if (organizationRoute.test(path) && expected < 400) {
    covered.add(`${method} ${path.split("?")[0].replace(/\/\d+(?=\/|$)/g, "/{id}")}`)
  }
  return result
}

async function verifyCode(email) {
  for (let attempt = 0; attempt < 20; attempt++) {
    const { messages } = await (await fetch(`${mail}/api/v1/messages`)).json()
    const message = messages.find(item => item.To.some(recipient => recipient.Address === email))
    if (message) {
      const details = await (await fetch(`${mail}/api/v1/message/${message.ID}`)).json()
      const code = details.Text.match(/認証コード：\s*(\d{6})/)?.[1]
      assert.ok(code, "Mailpit should contain a verification code")
      return code
    }
    await setTimeout(300)
  }
  assert.fail("Verification mail did not reach the isolated Mailpit")
}

async function register(email, displayName) {
  const client = session()
  await request(client, "POST", "/auth/signup", { body: { email, password, displayName }, expected: 201 })
  const code = await verifyCode(email)
  const verified = await request(client, "POST", "/auth/verify-email", { body: { email, password, code } })
  assert.equal(verified.status, "ACTIVE")
  const login = await request(client, "POST", "/auth/login", { body: { email, password } })
  assert.equal(login.scope, "ACCOUNT")
  client.token = login.accessToken
  assert.equal((await request(client, "GET", "/auth/me")).email, email)
  return client
}

async function select(client, tenantId) {
  const result = await request(client, "POST", "/auth/tenant-context", { body: { tenantId } })
  assert.equal(result.scope, "TENANT")
  assert.equal(result.tenantId, tenantId)
  client.token = result.accessToken
  assert.equal((await request(client, "GET", "/tenants/current")).id, tenantId)
}

async function issue(admin, email, branchId) {
  const invite = await request(admin, "POST", "/invitations", {
    body: { email, tenantRole: "MEMBER", branchId, branchRole: "STAFF" }, expected: 201,
  })
  assert.equal(invite.status, "PENDING")
  const match = invite.inviteUrl.match(/^\/invite#token=([A-Za-z0-9_-]{43})$/)
  assert.ok(match, "Issue response should contain a one-time invitation link")
  return { id: invite.id, token: match[1] }
}

async function accept(client, token, tenantId) {
  const accepted = await request(client, "POST", "/invitations/accept", { body: { token } })
  assert.equal(accepted.tenantId, tenantId)
  assert.equal(accepted.status, "ACCEPTED")
  assert.equal(accepted.accessToken, undefined)
  return accepted.membershipId
}

await request(anonymous, "GET", "/tenants/me", { expected: 401 })
const adminA = await register(emailFor("admin-a"), "O10 A Admin")
const adminB = await register(emailFor("admin-b"), "O10 B Admin")
await request(adminA, "POST", "/tenants", { body: { name: "O10 A" }, csrf: false, expected: 403 })
const a = await request(adminA, "POST", "/tenants", { body: { name: "O10 A" }, expected: 201 })
const b = await request(adminB, "POST", "/tenants", { body: { name: "O10 B" }, expected: 201 })
assert.deepEqual((await request(adminA, "GET", "/tenants/me")).items.map(item => item.tenantId), [a.id])
await request(adminA, "GET", "/branches", { expected: 403 })
await select(adminA, a.id)
await select(adminB, b.id)
assert.equal((await request(adminA, "PATCH", "/tenants/current", { body: { name: "O10 A updated" } })).name, "O10 A updated")
assert.equal((await request(adminB, "GET", "/tenants/current")).name, "O10 B")
const aBranch = await request(adminA, "POST", "/branches", { expected: 201, body: { name: "O10 A branch", address: "old address" } })
const bBranch = await request(adminB, "POST", "/branches", { expected: 201, body: { name: "O10 B branch" } })
await request(adminA, "POST", "/branches", { expected: 409, code: "ORG_BRANCH_CONFLICT", body: { name: "O10 A branch" } })
assert.equal((await request(adminA, "PATCH", `/branches/${aBranch.id}`, { body: { name: "O10 A renamed" } })).address, "old address")
assert.equal((await request(adminA, "PATCH", `/branches/${aBranch.id}`, { body: { name: "O10 A renamed", address: null } })).address, null)
assert.equal((await request(adminA, "GET", `/branches/${aBranch.id}`)).name, "O10 A renamed")
await request(adminA, "GET", `/branches/${bBranch.id}`, { expected: 404, code: "ORG_NOT_FOUND" })
assert.deepEqual((await request(adminA, "GET", "/branches?page=0&size=1")).items.map(item => item.id), [aBranch.id])
console.log("PASS company create/select/rename, branch create/list/read/update, A/B boundary and 401/403/404/409")

const staffEmail = emailFor("staff")
const inviteA = await issue(adminA, staffEmail, aBranch.id)
const inviteB = await issue(adminB, staffEmail, bBranch.id)
await request(adminA, "POST", "/invitations", {
  body: { email: staffEmail, tenantRole: "MEMBER", branchId: aBranch.id, branchRole: "STAFF" },
  expected: 409, code: "ORG_INVITATION_CONFLICT",
})
const pending = await request(adminA, "GET", `/invitations?branchId=${aBranch.id}&status=PENDING`)
assert.equal(pending.totalElements, 1)
assert.deepEqual(pending.items.map(item => item.id), [inviteA.id])
assert.ok(!JSON.stringify(pending).includes(inviteA.token))
assert.ok(!Object.hasOwn(pending.items[0], "tokenHash") && !Object.hasOwn(pending.items[0], "inviteUrl"))
const canceled = await issue(adminA, emailFor("cancel"), aBranch.id)
assert.equal((await request(adminA, "POST", `/invitations/${canceled.id}/revoke`, { body: {} })).status, "REVOKED")
const staff = await register(staffEmail, "O10 Staff")
const memberA = await accept(staff, inviteA.token, a.id)
await accept(staff, inviteB.token, b.id)
await request(staff, "POST", "/invitations/accept", { body: { token: inviteA.token }, expected: 400, code: "ORG_INVITATION_INVALID" })
const employees = await request(adminA, "GET", `/memberships?branchId=${aBranch.id}&status=ACTIVE`)
assert.deepEqual(employees.items.map(item => item.id), [memberA])
await select(staff, a.id)
assert.equal((await request(staff, "GET", `/branches/${aBranch.id}`)).id, aBranch.id)
await request(staff, "PATCH", `/branches/${aBranch.id}`, { body: { name: "denied" }, expected: 403, code: "ORG_FORBIDDEN" })
await request(adminA, "PUT", `/memberships/${memberA}/branches/${aBranch.id}`, {
  body: { role: "MANAGER", status: "ACTIVE" }, expected: 204,
})
assert.equal((await request(staff, "GET", `/memberships?branchId=${aBranch.id}`)).items[0].id, memberA)
await request(staff, "GET", `/memberships?branchId=${bBranch.id}`, { expected: 404, code: "ORG_NOT_FOUND" })
await select(staff, b.id)
assert.deepEqual((await request(staff, "GET", "/branches")).items.map(item => item.id), [bBranch.id])
await request(staff, "GET", `/branches/${aBranch.id}`, { expected: 404, code: "ORG_NOT_FOUND" })
await select(staff, a.id)
await request(adminA, "PATCH", `/memberships/${memberA}`, { body: { status: "INACTIVE" }, expected: 204 })
await request(staff, "GET", "/branches", { expected: 403, code: "ORG_MEMBERSHIP_REQUIRED" })
assert.deepEqual((await request(staff, "GET", "/tenants/me")).items.map(item => item.tenantId), [b.id])
await select(staff, b.id)
assert.equal((await request(staff, "GET", `/branches/${bBranch.id}`)).id, bBranch.id)
console.log("PASS invite issue/list/revoke, signup/Mailpit verification/accept, STAFF/MANAGER permissions, deactivation and B membership preservation")
assert.equal(covered.size, 15)
console.log(`PASS ${covered.size} distinct organization method/route combinations`)
