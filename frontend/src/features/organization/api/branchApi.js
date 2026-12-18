import { z } from "zod"
import { ApiError } from "../../../api/errors.js"

const branchIdSchema = z.string().regex(/^[1-9][0-9]*$/)

export const branchResponse = z.object({
  id: branchIdSchema,
  name: z.string().min(1),
  address: z.string().nullable(),
  status: z.enum(["ACTIVE", "INACTIVE"]),
})

function branchPath(branchId) {
  if (!branchIdSchema.safeParse(branchId).success) throw new ApiError("validation")
  return `/branches/${branchId}`
}

function readBranch(body, { expectedId, dispatched = false } = {}) {
  const parsed = branchResponse.safeParse(body)
  if (!parsed.success || (expectedId && parsed.data.id !== expectedId)) {
    const error = new ApiError("invalidResponse")
    error.dispatched = dispatched
    throw error
  }
  return parsed.data
}

function branchDetailsKey({ userId, tenantId, branchId }) {
  return ["organization", "branch", userId, tenantId, branchId]
}

export function branchDetailsQueryOptions(protectedApi, context) {
  const { userId, tenantId, branchId } = context
  return {
    queryKey: branchDetailsKey(context),
    enabled: userId != null && tenantId != null && branchIdSchema.safeParse(branchId).success,
    retry: false,
    refetchOnReconnect: false,
    refetchOnWindowFocus: false,
    queryFn: async ({ signal }) =>
      readBranch(await protectedApi.get(branchPath(branchId), { signal }), { expectedId: branchId }),
  }
}

function branchMutationOptions(queryClient, { userId, tenantId }, mutationFn) {
  return {
    retry: false,
    mutationFn,
    onSuccess: async branch => {
      queryClient.setQueryData(branchDetailsKey({ userId, tenantId, branchId: branch.id }), branch)
      await Promise.all(["branches", "branchOptions"].map(key => queryClient.invalidateQueries({
        queryKey: ["organization", key, userId, tenantId],
        refetchType: "none",
      })))
    },
  }
}

function branchPayload({ name, address }) {
  return address === undefined ? { name } : { name, address }
}

export function createBranchMutationOptions(protectedApi, queryClient, context) {
  return branchMutationOptions(queryClient, context, async values =>
    readBranch(await protectedApi.post("/branches", branchPayload(values)), { dispatched: true }),
  )
}

export function updateBranchMutationOptions(protectedApi, queryClient, context) {
  const { branchId } = context
  return branchMutationOptions(queryClient, context, async values =>
    readBranch(
      await protectedApi.patch(branchPath(branchId), branchPayload(values)),
      { expectedId: branchId, dispatched: true },
    ),
  )
}
