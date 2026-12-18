export const mockBranches = [
  {
    id: "1",
    name: "新宿店",
    address: "東京都新宿区",
    status: "ACTIVE",
  },
  {
    id: "2",
    name: "渋谷店",
    address: "東京都渋谷区",
    status: "ACTIVE",
  },
  {
    id: "3",
    name: "池袋店",
    address: "東京都豊島区",
    status: "ACTIVE",
  },
]

let nextBranchId =
  Math.max(0, ...mockBranches.map(branch => Number(branch.id))) + 1

export function createMockBranch({ name, address }) {
  const branch = {
    id: String(nextBranchId++),
    name,
    address,
    status: "ACTIVE",
  }

  mockBranches.push(branch)

  return branch
}

export function updateMockBranch(branchId, { name, address }) {
  const index = mockBranches.findIndex(branch => branch.id === branchId)

  if (index === -1) {
    return undefined
  }

  const updatedBranch = {
    ...mockBranches[index],
    name,
    address,
  }

  mockBranches[index] = updatedBranch

  return updatedBranch
}

export const mockMemberships = [
  {
    id: "101",
    userId: "201",
    displayName: "山田 太郎",
    role: "HQ_ADMIN",
    status: "ACTIVE",
    branches: [],
  },
  {
    id: "102",
    userId: "202",
    displayName: "佐藤 花子",
    role: "MEMBER",
    status: "ACTIVE",
    branches: [
      {
        branchId: "1",
        role: "MANAGER",
        status: "ACTIVE",
      },
    ],
  },
  {
    id: "103",
    userId: "203",
    displayName: "田中 健太",
    role: "MEMBER",
    status: "ACTIVE",
    branches: [
      {
        branchId: "1",
        role: "STAFF",
        status: "ACTIVE",
      },
      {
        branchId: "2",
        role: "STAFF",
        status: "ACTIVE",
      },
    ],
  },
  {
    id: "104",
    userId: "204",
    displayName: "鈴木 美咲",
    role: "MEMBER",
    status: "ACTIVE",
    branches: [
      {
        branchId: "3",
        role: "STAFF",
        status: "ACTIVE",
      },
    ],
  },
]

export function updateMockTenantMembership(membershipId, { role, status }) {
  const index = mockMemberships.findIndex(member => member.id === membershipId)

  if (index === -1) {
    return { ok: false, reason: "NOT_FOUND" }
  }

  if (
    !["HQ_ADMIN", "MEMBER"].includes(role) ||
    !["ACTIVE", "INACTIVE"].includes(status)
  ) {
    return { ok: false, reason: "INVALID_VALUES" }
  }

  const member = mockMemberships[index]

  const removesActiveHqAdmin =
    member.role === "HQ_ADMIN" &&
    member.status === "ACTIVE" &&
    (role !== "HQ_ADMIN" || status !== "ACTIVE")

  if (removesActiveHqAdmin) {
    const hasAnotherActiveHqAdmin = mockMemberships.some(
      other =>
        other.id !== membershipId &&
        other.role === "HQ_ADMIN" &&
        other.status === "ACTIVE",
    )

    if (!hasAnotherActiveHqAdmin) {
      return { ok: false, reason: "LAST_ACTIVE_HQ_ADMIN" }
    }
  }

  const updatedMembership = {
    ...member,
    role,
    status,
    branches:
      status === "INACTIVE"
        ? member.branches.map(assignment => ({
            ...assignment,
            status: "INACTIVE",
          }))
        : member.branches,
  }

  mockMemberships[index] = updatedMembership

  return { ok: true, membership: updatedMembership }
}

export function putMockBranchMembership(
  membershipId,
  branchId,
  { role, status },
) {
  const index = mockMemberships.findIndex(member => member.id === membershipId)

  if (index === -1) {
    return { ok: false, reason: "NOT_FOUND" }
  }

  const member = mockMemberships[index]

  if (member.status !== "ACTIVE") {
    return { ok: false, reason: "MEMBERSHIP_INACTIVE" }
  }

  const branch = mockBranches.find(
    branch => branch.id === branchId && branch.status === "ACTIVE",
  )

  if (!branch) {
    return { ok: false, reason: "BRANCH_NOT_FOUND" }
  }

  if (
    !["MANAGER", "STAFF"].includes(role) ||
    !["ACTIVE", "INACTIVE"].includes(status)
  ) {
    return { ok: false, reason: "INVALID_VALUES" }
  }

  const assignmentIndex = member.branches.findIndex(
    assignment => assignment.branchId === branchId,
  )

  const assignments = [...member.branches]

  if (assignmentIndex === -1) {
    if (status === "INACTIVE") {
      return { ok: true, membership: member }
    }

    assignments.push({
      branchId,
      role,
      status,
    })
  } else {
    const assignment = assignments[assignmentIndex]

    assignments[assignmentIndex] = {
      ...assignment,
      role: status === "INACTIVE" ? assignment.role : role,
      status,
    }
  }

  const updatedMembership = {
    ...member,
    branches: assignments,
  }

  mockMemberships[index] = updatedMembership

  return { ok: true, membership: updatedMembership }
}
const mockInvitationNow = Date.now()
const mockInvitationHour = 60 * 60 * 1000

export const mockInvitations = [
  {
    id: "301",
    email: "staff@example.com",
    tenantRole: "MEMBER",
    branchId: "1",
    branchRole: "STAFF",
    status: "PENDING",
    expiresAt: new Date(
      mockInvitationNow + 20 * mockInvitationHour,
    ).toISOString(),
  },
  {
    id: "302",
    email: "manager@example.com",
    tenantRole: "MEMBER",
    branchId: "2",
    branchRole: "MANAGER",
    status: "ACCEPTED",
    expiresAt: new Date(
      mockInvitationNow + 10 * mockInvitationHour,
    ).toISOString(),
  },
  {
    id: "303",
    email: "admin@example.com",
    tenantRole: "HQ_ADMIN",
    branchId: null,
    branchRole: null,
    status: "REVOKED",
    expiresAt: new Date(
      mockInvitationNow + 15 * mockInvitationHour,
    ).toISOString(),
  },
  {
    id: "304",
    email: "expired@example.com",
    tenantRole: "MEMBER",
    branchId: "3",
    branchRole: "STAFF",
    status: "PENDING",
    expiresAt: new Date(
      mockInvitationNow - 2 * mockInvitationHour,
    ).toISOString(),
  },
]

export function getMockInvitationDisplayStatus(invitation, now = Date.now()) {
  if (
    invitation.status === "PENDING" &&
    Date.parse(invitation.expiresAt) <= now
  ) {
    return "EXPIRED"
  }

  return invitation.status
}

export function createMockInvitation(
  { email, tenantRole, branchId, branchRole },
  now = Date.now(),
) {
  const duplicate = mockInvitations.some(
    invitation =>
      invitation.email === email &&
      getMockInvitationDisplayStatus(invitation, now) === "PENDING",
  )

  if (duplicate) {
    return {
      ok: false,
      reason: "DUPLICATE_PENDING",
    }
  }

  if (tenantRole === "MEMBER") {
    const branch = mockBranches.find(
      branch => branch.id === branchId && branch.status === "ACTIVE",
    )

    if (!branch) {
      return {
        ok: false,
        reason: "BRANCH_NOT_FOUND",
      }
    }
  }

  const nextId =
    Math.max(0, ...mockInvitations.map(invitation => Number(invitation.id))) + 1

  const invitation = {
    id: String(nextId),
    email,
    tenantRole,
    branchId: tenantRole === "HQ_ADMIN" ? null : branchId,
    branchRole: tenantRole === "HQ_ADMIN" ? null : branchRole,
    status: "PENDING",
    expiresAt: new Date(now + 24 * 60 * 60 * 1000).toISOString(),
  }

  mockInvitations.unshift(invitation)

  return {
    ok: true,
    invitation,
  }
}
export function revokeMockInvitation(invitationId) {
  const index = mockInvitations.findIndex(
    invitation => invitation.id === invitationId,
  )

  if (index === -1) {
    return {
      ok: false,
      reason: "INVITATION_NOT_FOUND",
    }
  }

  const invitation = mockInvitations[index]

  if (invitation.status !== "PENDING") {
    return {
      ok: false,
      reason: "STATE_CONFLICT",
    }
  }

  const revoked = {
    ...invitation,
    status: "REVOKED",
  }

  mockInvitations[index] = revoked

  return {
    ok: true,
    invitation: revoked,
  }
}
const mockTenantScenario = "unaffiliated"

const initialMockTenants = [
  {
    tenantId: "10",
    name: "株式会社つなぐ",
    membershipId: "101",
    role: "HQ_ADMIN",
  },
  {
    tenantId: "20",
    name: "株式会社さくら",
    membershipId: "201",
    role: "MEMBER",
  },
]

export const mockTenants =
  mockTenantScenario === "unaffiliated"
    ? []
    : initialMockTenants.map(tenant => ({ ...tenant }))

export function createMockTenant({ name }, tenants = mockTenants) {
  if (tenants.length > 0) {
    return {
      ok: false,
      reason: "FORBIDDEN",
    }
  }

  const nextTenantId =
    Math.max(0, ...initialMockTenants.map(tenant => Number(tenant.tenantId))) +
    1

  const nextMembershipId =
    Math.max(
      0,
      ...initialMockTenants.map(tenant => Number(tenant.membershipId)),
    ) + 1

  const tenant = {
    tenantId: String(nextTenantId),
    name,
    membershipId: String(nextMembershipId),
    role: "HQ_ADMIN",
  }

  tenants.push(tenant)

  return {
    ok: true,
    tenant,
  }
}
export function updateMockTenant(tenantId, { name }, tenants = mockTenants) {
  const index = tenants.findIndex(tenant => tenant.tenantId === tenantId)

  if (index === -1) {
    return {
      ok: false,
      reason: "TENANT_NOT_FOUND",
    }
  }

  const tenant = tenants[index]

  if (tenant.role !== "HQ_ADMIN") {
    return {
      ok: false,
      reason: "FORBIDDEN",
    }
  }

  const updated = {
    ...tenant,
    name,
  }

  tenants[index] = updated

  return {
    ok: true,
    tenant: updated,
  }
}

let mockSelectedTenantId = null

export function selectMockTenant(tenantId) {
  const tenant = mockTenants.find(tenant => tenant.tenantId === tenantId)

  if (!tenant) {
    return {
      ok: false,
      reason: "TENANT_NOT_FOUND",
    }
  }

  mockSelectedTenantId = tenant.tenantId

  return {
    ok: true,
    tenant,
  }
}

export function getMockSelectedTenant() {
  return (
    mockTenants.find(tenant => tenant.tenantId === mockSelectedTenantId) ?? null
  )
}
