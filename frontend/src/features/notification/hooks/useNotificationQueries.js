import { useLayoutEffect, useState, useSyncExternalStore } from "react"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { notificationApi } from "../api/notificationApi.js"
import { createNotificationReadFlow } from "../lib/notificationReadFlow.js"
import { notificationQueryScope } from "../lib/notificationQueryScope.js"

// The request carries no user or tenant: the backend resolves both from the session.
// The key still includes them so cached data never crosses a user or company boundary.
export function useNotifications(context, params, { blocked = false } = {}) {
  const { ready, listKey } = notificationQueryScope(context)
  return useQuery({
    queryKey: listKey(params),
    enabled: ready && !blocked,
    retry: false,
    refetchOnMount: "always",
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: ({ signal }) => notificationApi.getNotifications(params, signal),
  })
}

export function useNotificationReadFlow(context) {
  const client = useQueryClient()
  const [flow] = useState(() => createNotificationReadFlow())
  const state = useSyncExternalStore(flow.subscribe, flow.getSnapshot, flow.getSnapshot)
  useLayoutEffect(() => {
    flow.activate()
    return () => flow.deactivate()
  }, [flow])

  // Capture the scope when the click happens. A late PATCH result may still mark
  // that user's/company's cached lists stale even after the screen was left,
  // but it never touches another scope and never starts a GET.
  function markRead(id, refetch) {
    const { baseKey, ready } = notificationQueryScope(context)
    if (!ready) return Promise.resolve(false)
    const write = async () => {
      const result = await notificationApi.markRead(id)
      client.invalidateQueries({ queryKey: baseKey, refetchType: "none" })
      return result
    }
    return flow.submit(id, write, refetch)
  }

  function discardCache() {
    const { baseKey, ready } = notificationQueryScope(context)
    if (ready) client.removeQueries({ queryKey: baseKey })
  }

  return { flow, state, markRead, discardCache }
}
