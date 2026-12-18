import { z } from "zod"
import { ApiError } from "../../../api/errors.js"
import { branchListQueryOptions } from "./branchListQuery.js"
import { myTenantsQueryOptions } from "./myTenantsQuery.js"

export const organizationId = z.string().regex(/^[1-9][0-9]{0,18}$/)
  .refine(id => id.length < 19 || id <= "9223372036854775807")
const status = z.enum(["ACTIVE", "INACTIVE"])
const tenantRole = z.enum(["HQ_ADMIN", "MEMBER"])
const branchRole = z.enum(["MANAGER", "STAFF"])
const invitationStatus = z.enum(["PENDING", "ACCEPTED", "REVOKED"])
const tenantResponse = z.object({ id: organizationId, name: z.string().min(1), status })
const membership = z.object({
  id: organizationId, userId: organizationId, displayName: z.string().nullable(), role: tenantRole, status,
  branches: z.array(z.object({ branchId: organizationId, role: branchRole, status })),
})
const invitationSummary = z.object({
  id: organizationId, email: z.string().min(1), status: invitationStatus,
  expired: z.boolean(), expiresAt: z.iso.datetime(),
})
const invitationIssued = invitationSummary.pick({ id: true, status: true, expiresAt: true }).extend({
  inviteUrl: z.string().regex(/^\/invite#token=[A-Za-z0-9_-]{43}$/),
})

function read(schema, body, { dispatched = false, id } = {}) {
  const result = schema.safeParse(body)
  if (result.success && (id === undefined || result.data.id === id)) return result.data
  const error = new ApiError("invalidResponse")
  error.dispatched = dispatched
  throw error
}

function pageSchema(item) {
  return z.object({
    items: z.array(item), page: z.number().int().nonnegative(), size: z.number().int().min(1).max(100),
    totalPages: z.number().int().nonnegative(), totalElements: z.number().int().nonnegative(),
  })
}

function options(key, context, queryFn) {
  const { userId, tenantId } = context
  return {
    queryKey: ["organization", key, userId, tenantId],
    enabled: userId != null && tenantId != null, queryFn, retry: false,
    refetchOnReconnect: false, refetchOnWindowFocus: false,
  }
}

export function currentTenantOptions(api, context) {
  return options("currentTenant", context, async ({ signal }) =>
    read(tenantResponse, await api.get("/tenants/current", { signal }), { id: context.tenantId }))
}

export function renameTenantOptions(api, client, context) {
  return {
    retry: false,
    mutationFn: async ({ name }) => read(tenantResponse, await api.patch("/tenants/current", { name }), {
      dispatched: true, id: context.tenantId,
    }),
    onSuccess: async tenant => {
      client.setQueryData(currentTenantOptions(api, context).queryKey, tenant)
      await client.invalidateQueries({ queryKey: myTenantsQueryOptions(api, context.userId).queryKey })
    },
  }
}

async function fetchPages(readPage, match) {
  const items = []
  let page = 0
  for (;;) {
    const result = await readPage(page)
    if (result.page !== page) throw new ApiError("invalidResponse")
    if (match) {
      const found = result.items.find(match)
      if (found) return found
    } else items.push(...result.items)
    page++
    if (page >= result.totalPages) return match ? null : items
  }
}

export function activeBranchOptions(api, context) {
  return options("branchOptions", context, ({ signal }) => fetchPages(page =>
    branchListQueryOptions(api, { ...context, size: 100, status: "ACTIVE", page }).queryFn({ signal }),
  ))
}

const membershipPage = pageSchema(membership)
function loadMembers(api, params, signal) {
  return api.get("/memberships", { params, signal }).then(body => read(membershipPage, body))
}

export function membershipListOptions(api, context, { branchId, status, page, enabled = true }) {
  const params = { status, page, ...(branchId ? { branchId } : {}) }
  const result = options("memberships", context, ({ signal }) => loadMembers(api, params, signal))
  return { ...result, enabled: result.enabled && enabled, queryKey: [...result.queryKey, params] }
}

export function membershipEditorOptions(api, context, { membershipId, branchId, enabled }) {
  const result = options("memberships", context, async ({ signal }) => {
    const match = row => row.id === membershipId
    const fromStatus = status => fetchPages(page =>
      loadMembers(api, { status, page, size: 100, ...(branchId ? { branchId } : {}) }, signal), match)
    return (await fromStatus("ACTIVE")) ?? fromStatus("INACTIVE")
  })
  return {
    ...result, enabled: result.enabled && enabled && organizationId.safeParse(membershipId).success,
    queryKey: [...result.queryKey, "editor", membershipId, branchId ?? ""],
  }
}

function membershipPath(membershipId) {
  return `/memberships/${organizationId.parse(membershipId)}`
}

export function updateMembership(api, membershipId, { role, status }) {
  return api.patch(membershipPath(membershipId), { role, status })
}

export function updateBranchMembership(api, membershipId, branchId, { role, status }) {
  return api.put(`${membershipPath(membershipId)}/branches/${organizationId.parse(branchId)}`, { role, status })
}

const invitationPage = pageSchema(invitationSummary)
export function invitationListOptions(api, context, { branchId, status, page }) {
  const params = { page, ...(branchId ? { branchId } : {}), ...(status ? { status } : {}) }
  const result = options("invitations", context, async ({ signal }) =>
    read(invitationPage, await api.get("/invitations", { params, signal })))
  return { ...result, queryKey: [...result.queryKey, params] }
}

export async function issueInvitation(api, { email, tenantRole, branchId, branchRole }) {
  const body = await api.post("/invitations", { email, tenantRole, branchId, branchRole })
  return read(invitationIssued, body, { dispatched: true })
}

export async function revokeInvitation(api, id) {
  const result = await api.post(`/invitations/${organizationId.parse(id)}/revoke`, {})
  return read(invitationSummary, result, { dispatched: true, id })
}
