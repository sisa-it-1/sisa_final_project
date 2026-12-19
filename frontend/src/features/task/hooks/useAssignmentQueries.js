import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { taskApi } from "../api/taskApi"

export function useAssignments(tenantId, params = {}) {
  return useQuery({
    queryKey: ["assignments", tenantId, params],
    enabled: Boolean(tenantId),
    retry: false,
    queryFn: async ({ signal }) => {
      const result = await taskApi.getAssignments(tenantId, params, signal)
      return result.items ?? result.content ?? []
    },
  })
}

export function useAssignment(tenantId, assignmentId) {
  return useQuery({
    queryKey: ["assignments", tenantId, "detail", assignmentId],
    enabled: Boolean(tenantId && assignmentId),
    retry: false,
    queryFn: ({ signal }) => taskApi.getAssignment(tenantId, assignmentId, signal),
  })
}

export function useUpdateAssignee(tenantId, assignmentId) {
  const queryClient = useQueryClient()

  return useMutation({
    mutationFn: (data) => taskApi.updateAssignee(tenantId, assignmentId, data),
    onSuccess: (result) => {
      queryClient.setQueryData(
        ["assignments", tenantId, "detail", assignmentId],
        result,
      )
      queryClient.invalidateQueries({ queryKey: ["assignments", tenantId] })
    },
  })
}
