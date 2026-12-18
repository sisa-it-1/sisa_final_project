import { z } from "zod"
import { ApiError } from "../../../api/errors.js"

const tenantId = z.string().regex(/^[1-9][0-9]*$/)
const myTenantsResponse = z.object({
  items: z.array(z.object({
    tenantId,
    name: z.string().min(1),
    membershipId: tenantId,
    role: z.enum(["HQ_ADMIN", "MEMBER"]),
  })),
})

export function myTenantsQueryOptions(protectedApi, userId) {
  return {
    queryKey: ["organization", "myTenants", userId],
    enabled: userId != null,
    retry: false,
    refetchOnReconnect: false,
    refetchOnWindowFocus: false,
    queryFn: async ({ signal }) => {
      const body = await protectedApi.get("/tenants/me", { signal })
      const result = myTenantsResponse.safeParse(body)
      if (!result.success) throw new ApiError("invalidResponse")
      return result.data.items
    },
  }
}
