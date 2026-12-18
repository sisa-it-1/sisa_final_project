import { z } from "zod"
import { getApiErrorKey } from "../../../api/errorMessages.js"
import { ApiError } from "../../../api/errors.js"
import { myTenantsQueryOptions } from "./myTenantsQuery.js"

const id = z.string().regex(/^[1-9][0-9]*$/)
const acceptanceResponse = z.object({
  tenantId: id,
  membershipId: id,
  branchId: id.nullable(),
  status: z.literal("ACCEPTED"),
})

const errorKeys = {
  ORG_INVITATION_INVALID: "organization.invitations.accept.errors.invalid",
  ORG_INVITATION_FORBIDDEN: "organization.invitations.accept.errors.forbidden",
  ORG_MEMBERSHIP_CONFLICT: "organization.invitations.accept.errors.conflict",
}

function isUnconfirmed(error) {
  return error?.dispatched === true && (error.status == null || error.status >= 500)
}

export function invitationAcceptanceErrorKey(error) {
  if (isUnconfirmed(error)) return "organization.invitations.accept.errors.unconfirmed"
  if (Object.hasOwn(errorKeys, error?.code)) return errorKeys[error.code]
  return getApiErrorKey(error)
}

export async function acceptInvitation({ protectedApi, queryClient, userId, token, signal }) {
  if (typeof token !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(token)) {
    throw new ApiError("validation", { status: 400, code: "ORG_INVITATION_INVALID" })
  }

  const { queryKey } = myTenantsQueryOptions(protectedApi, userId)
  try {
    const body = await protectedApi.post("/invitations/accept", { token }, { signal })
    const result = acceptanceResponse.safeParse(body)
    if (!result.success) {
      const error = new ApiError("invalidResponse")
      error.dispatched = true
      throw error
    }
    await queryClient.invalidateQueries({ queryKey, exact: true, refetchType: "none" })
    return result.data
  } catch (error) {
    if (isUnconfirmed(error)) {
      await queryClient.invalidateQueries({ queryKey, exact: true, refetchType: "none" })
    }
    throw error
  }
}
