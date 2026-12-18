import { useQuery } from "@tanstack/react-query"
import { useAuth } from "../../auth/hooks/useAuth.js"
import { organizationApi } from "../api/organizationApi.js"

export function useMyMemberships() {
  const { user, status } = useAuth()
  const userId = user?.userId

  return useQuery({
    queryKey: ["organization", "memberships", userId],
    queryFn: ({ signal }) => organizationApi.getMyMemberships(signal),
    enabled: status === "authenticated" && Number.isSafeInteger(userId) && userId > 0,
    staleTime: 60 * 1000,
  })
}
