import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { taskApi } from "../api/taskApi"
import { taskQueryScope } from "../lib/taskQueryScope.js"

export function useTasks(context, params) {
  const { tenantId, ready, tasksKey } = taskQueryScope(context)
  return useQuery({
    queryKey: [...tasksKey, "list", params],
    enabled: ready,
    retry: false,
    queryFn: ({ signal }) => taskApi.getTasks(tenantId, params, signal),
  })
}

export function useTask(context, taskId) {
  const { tenantId, ready, tasksKey } = taskQueryScope(context)
  return useQuery({
    queryKey: [...tasksKey, "detail", taskId],
    enabled: ready && Boolean(taskId),
    retry: false,
    refetchOnMount: "always",
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: ({ signal }) => taskApi.getTask(tenantId, taskId, signal),
  })
}

export function useCreateTask(context) {
  const { tenantId, tasksKey } = taskQueryScope(context)
  const client = useQueryClient()
  return useMutation({
    retry: false,
    mutationFn: data => taskApi.createTask(tenantId, data),
    onSuccess: () => client.invalidateQueries({ queryKey: tasksKey, refetchType: "none" }),
  })
}

export function useUpdateTask(context, taskId) {
  const { tenantId, tasksKey } = taskQueryScope(context)
  const client = useQueryClient()
  return useMutation({
    retry: false,
    mutationFn: data => taskApi.updateTask(tenantId, taskId, data),
    onSuccess: () => client.invalidateQueries({ queryKey: tasksKey, refetchType: "none" }),
  })
}

export function usePublishTask(context, taskId) {
  const { tenantId, tasksKey, assignmentsKey } = taskQueryScope(context)
  const client = useQueryClient()
  return useMutation({
    retry: false,
    mutationFn: data => taskApi.publishTask(tenantId, taskId, data),
    onSuccess: () => Promise.all([
      client.invalidateQueries({ queryKey: tasksKey, refetchType: "none" }),
      client.invalidateQueries({ queryKey: assignmentsKey, refetchType: "none" }),
    ]),
  })
}

export function useCancelTask(context, taskId) {
  const { tenantId, tasksKey, assignmentsKey } = taskQueryScope(context)
  const client = useQueryClient()
  return useMutation({
    retry: false,
    mutationFn: data => taskApi.cancelTask(tenantId, taskId, data),
    onSuccess: () => Promise.all([
      client.invalidateQueries({ queryKey: tasksKey, refetchType: "none" }),
      client.invalidateQueries({ queryKey: assignmentsKey, refetchType: "none" }),
    ]),
  })
}
