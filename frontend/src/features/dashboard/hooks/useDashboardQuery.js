import { useCallback } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { dashboardApi } from "../api/dashboardApi.js"
import { dashboardQueryScope } from "../lib/dashboardQueryScope.js"

// The backend answers with Cache-Control: no-store. The key includes the user and
// the company so cached figures never cross a user or company boundary.
export function useDashboard(context, { blocked = false } = {}) {
  const { ready, tenantId, key } = dashboardQueryScope(context)
  return useQuery({
    queryKey: key,
    enabled: ready && !blocked,
    retry: false,
    refetchOnMount: "always",
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: ({ signal }) => dashboardApi.getDashboard(tenantId, signal),
  })
}

export function useDiscardDashboardCache(context) {
  const client = useQueryClient()
  const { ready, userId, tenantId } = dashboardQueryScope(context)
  return useCallback(() => {
    if (ready) client.removeQueries({ queryKey: ["dashboard", userId, tenantId] })
  }, [client, ready, userId, tenantId])
}
