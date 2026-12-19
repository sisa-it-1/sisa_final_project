import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { taskApi } from "../api/taskApi"

export function useTasks(tenantId, status) {
  return useQuery({
    queryKey: ["tasks", tenantId, status],
    enabled: Boolean(tenantId),
    queryFn: async ({ signal }) => {
      const params = status ? { status } : {}
      const result = await taskApi.getTasks(tenantId, params, signal)
      return result.content ?? result.items ?? []
    },
  })
}

export function useTask(tenantId, taskId) {
  return useQuery({
    queryKey: ["tasks", tenantId, "detail", taskId],
    enabled: Boolean(tenantId && taskId),
    queryFn: ({ signal }) => taskApi.getTask(tenantId, taskId, signal),
  })
}

export function useCreateTask(tenantId) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: data => taskApi.createTask(tenantId, data),
    onSuccess: () => client.invalidateQueries({ queryKey: ["tasks", tenantId] }),
  })
}

export function useUpdateTask(tenantId, taskId) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: data => taskApi.updateTask(tenantId, taskId, data),
    onSuccess: data => {
      client.setQueryData(["tasks", tenantId, "detail", taskId], data)
      client.invalidateQueries({ queryKey: ["tasks", tenantId] })
    },
  })
}

export function usePublishTask(tenantId, taskId) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: data => taskApi.publishTask(tenantId, taskId, data),
    onSuccess: () => client.invalidateQueries({ queryKey: ["tasks", tenantId] }),
  })
}

export function useCancelTask(tenantId, taskId) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: data => taskApi.cancelTask(tenantId, taskId, data),
    onSuccess: () => client.invalidateQueries({ queryKey: ["tasks", tenantId] }),
  })
}
