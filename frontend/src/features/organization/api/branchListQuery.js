import { z } from "zod"
import { ApiError } from "../../../api/errors.js"

const branchStatus = z.enum(["ACTIVE", "INACTIVE"])
const branchPageResponse = z.object({
  items: z.array(z.object({
    id: z.string().regex(/^[1-9][0-9]*$/),
    name: z.string().min(1),
    address: z.string().nullable(),
    status: branchStatus,
  })),
  page: z.number().int().nonnegative(),
  size: z.number().int().min(1).max(100),
  totalElements: z.number().int().nonnegative(),
  totalPages: z.number().int().nonnegative(),
})

export function branchListQueryOptions(
  protectedApi,
  { userId, tenantId, page = 0, size = 20, status = "ACTIVE" },
) {
  return {
    queryKey: ["organization", "branches", userId, tenantId, status, page, size],
    enabled: userId != null && tenantId != null,
    retry: false,
    refetchOnReconnect: false,
    refetchOnWindowFocus: false,
    queryFn: async ({ signal }) => {
      const body = await protectedApi.get("/branches", { signal, params: { page, size, status } })
      const result = branchPageResponse.safeParse(body)
      if (!result.success) throw new ApiError("invalidResponse")
      return result.data
    },
  }
}
