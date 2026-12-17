import { mockTenants } from "./organization.js"

export const mockInviteeEmail = "invitee@example.com"

export const mockAcceptanceTokens = {
  pending: `mock_${"a".repeat(38)}`,
  expired: `mock_${"b".repeat(38)}`,
  revoked: `mock_${"c".repeat(38)}`,
  accepted: `mock_${"d".repeat(38)}`,
  forbidden: `mock_${"e".repeat(38)}`,
  conflict: `mock_${"f".repeat(38)}`,
}

const HOUR = 60 * 60 * 1000

export function createMockAcceptanceInvitations(now = Date.now()) {
  const baseInvitation = {
    tenantId: "30",
    tenantName: "株式会社東京",
    email: mockInviteeEmail,
    tenantRole: "MEMBER",
    branchId: "31",
    branchRole: "STAFF",
    status: "PENDING",
    expiresAt: new Date(now + 24 * HOUR).toISOString(),
  }

  return [
    {
      ...baseInvitation,
      token: mockAcceptanceTokens.pending,
    },
    {
      ...baseInvitation,
      token: mockAcceptanceTokens.expired,
      expiresAt: new Date(now - HOUR).toISOString(),
    },
    {
      ...baseInvitation,
      token: mockAcceptanceTokens.revoked,
      status: "REVOKED",
    },
    {
      ...baseInvitation,
      token: mockAcceptanceTokens.accepted,
      status: "ACCEPTED",
    },
    {
      ...baseInvitation,
      token: mockAcceptanceTokens.forbidden,
      email: "other@example.com",
    },
    {
      ...baseInvitation,
      token: mockAcceptanceTokens.conflict,
      tenantId: "10",
      tenantName: "株式会社つなぐ",
    },
  ]
}

const mockAcceptanceInvitations = createMockAcceptanceInvitations()

export function acceptMockInvitation(
  token,
  {
    email = mockInviteeEmail,
    tenants = mockTenants,
    invitations = mockAcceptanceInvitations,
    now = Date.now(),
  } = {},
) {
  if (typeof token !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(token)) {
    return {
      ok: false,
      reason: "ORG_INVITATION_INVALID",
    }
  }

  const invitation = invitations.find(invitation => invitation.token === token)

  if (
    !invitation ||
    invitation.status !== "PENDING" ||
    Date.parse(invitation.expiresAt) <= now
  ) {
    return {
      ok: false,
      reason: "ORG_INVITATION_INVALID",
    }
  }

  if (invitation.email !== email) {
    return {
      ok: false,
      reason: "ORG_INVITATION_FORBIDDEN",
    }
  }

  const existingMembership = tenants.some(
    tenant => tenant.tenantId === invitation.tenantId,
  )

  if (existingMembership) {
    return {
      ok: false,
      reason: "ORG_MEMBERSHIP_CONFLICT",
    }
  }

  const nextMembershipId =
    Math.max(299, ...tenants.map(tenant => Number(tenant.membershipId))) + 1

  const membership = {
    tenantId: invitation.tenantId,
    name: invitation.tenantName,
    membershipId: String(nextMembershipId),
    role: invitation.tenantRole,
  }

  tenants.push(membership)

  invitation.status = "ACCEPTED"

  return {
    ok: true,
    data: {
      tenantId: membership.tenantId,
      membershipId: membership.membershipId,
      branchId: invitation.branchId,
      status: invitation.status,
    },
  }
}
