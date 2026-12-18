import { z } from "zod"
import { ApiError } from "../../../api/errors.js"
import { myTenantsQueryOptions } from "./myTenantsQuery.js"

const tenantResponse = z.object({
  id: z.string().regex(/^[1-9][0-9]*$/),
  name: z.string().min(1),
  status: z.literal("ACTIVE"),
})

export function createTenantMutationOptions(protectedApi, queryClient, userId) {
  const { queryKey } = myTenantsQueryOptions(protectedApi, userId)

  return {
    retry: false,
    mutationFn: async ({ name }) => {
      const body = await protectedApi.post("/tenants", { name })
      const result = tenantResponse.safeParse(body)
      if (!result.success) {
        const error = new ApiError("invalidResponse")
        error.dispatched = true
        throw error
      }
      return result.data
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey, exact: true, refetchType: "none" }),
  }
}

export function isTenantCreationUnconfirmed(error) {
  return error?.dispatched === true && (error.status == null || error.status >= 500)
}
