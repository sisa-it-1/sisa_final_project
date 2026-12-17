import assert from "node:assert/strict"
import test from "node:test"
import {
  mockAcceptanceTokens,
  createMockAcceptanceInvitations,
  acceptMockInvitation,
} from "../src/features/organization/mocks/invitationAcceptance.js"

function createTestContext() {
  const now = Date.now()

  return {
    now,
    tenants: [],
    invitations: createMockAcceptanceInvitations(now),
  }
}

test("accepts valid invitation", () => {
  const context = createTestContext()

  const result = acceptMockInvitation(mockAcceptanceTokens.pending, context)

  assert.equal(result.ok, true)
  assert.equal(result.data.tenantId, "30")
  assert.equal(result.data.branchId, "31")
  assert.equal(result.data.status, "ACCEPTED")
  assert.equal(context.tenants.length, 1)

  assert.equal(context.tenants[0].role, "MEMBER")
  assert.equal(context.tenants[0].membershipId, result.data.membershipId)
})

test("rejects missing or malformed token", () => {
  const context = createTestContext()

  for (const token of [null, "", "invalid-token"]) {
    const result = acceptMockInvitation(token, context)

    assert.equal(result.ok, false)
    assert.equal(result.reason, "ORG_INVITATION_INVALID")
  }

  assert.equal(context.tenants.length, 0)
})

test("rejects unknown token", () => {
  const context = createTestContext()

  const result = acceptMockInvitation(`mock_${"z".repeat(38)}`, context)

  assert.equal(result.ok, false)
  assert.equal(result.reason, "ORG_INVITATION_INVALID")
})

test("rejects expired invitation", () => {
  const context = createTestContext()

  const result = acceptMockInvitation(mockAcceptanceTokens.expired, context)

  assert.equal(result.ok, false)
  assert.equal(result.reason, "ORG_INVITATION_INVALID")
  assert.equal(context.tenants.length, 0)
})

test("rejects revoked invitation", () => {
  const context = createTestContext()

  const result = acceptMockInvitation(mockAcceptanceTokens.revoked, context)

  assert.equal(result.ok, false)
  assert.equal(result.reason, "ORG_INVITATION_INVALID")
  assert.equal(context.tenants.length, 0)
})

test("rejects previously accepted invitation", () => {
  const context = createTestContext()

  const result = acceptMockInvitation(mockAcceptanceTokens.accepted, context)

  assert.equal(result.ok, false)
  assert.equal(result.reason, "ORG_INVITATION_INVALID")
  assert.equal(context.tenants.length, 0)
})

test("rejects invitation for another email", () => {
  const context = createTestContext()

  const result = acceptMockInvitation(mockAcceptanceTokens.forbidden, context)

  assert.equal(result.ok, false)
  assert.equal(result.reason, "ORG_INVITATION_FORBIDDEN")
  assert.equal(context.tenants.length, 0)
})

test("rejects existing active tenant membership", () => {
  const context = createTestContext()

  context.tenants.push({
    tenantId: "10",
    name: "株式会社つなぐ",
    membershipId: "101",
    role: "HQ_ADMIN",
  })

  const result = acceptMockInvitation(mockAcceptanceTokens.conflict, context)

  assert.equal(result.ok, false)
  assert.equal(result.reason, "ORG_MEMBERSHIP_CONFLICT")
  assert.equal(context.tenants.length, 1)
})

test("rejects repeated invitation acceptance", () => {
  const context = createTestContext()

  const first = acceptMockInvitation(mockAcceptanceTokens.pending, context)

  const second = acceptMockInvitation(mockAcceptanceTokens.pending, context)

  assert.equal(first.ok, true)
  assert.equal(second.ok, false)
  assert.equal(second.reason, "ORG_INVITATION_INVALID")
  assert.equal(context.tenants.length, 1)
})

test("rejects invitation at exact expiration time", () => {
  const context = createTestContext()

  const invitation = context.invitations.find(
    invitation => invitation.token === mockAcceptanceTokens.pending,
  )

  context.now = Date.parse(invitation.expiresAt)

  const result = acceptMockInvitation(mockAcceptanceTokens.pending, context)

  assert.equal(result.ok, false)
  assert.equal(result.reason, "ORG_INVITATION_INVALID")
})
