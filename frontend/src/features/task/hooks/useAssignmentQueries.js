import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { taskApi } from "../api/taskApi"
import { taskQueryScope } from "../lib/taskQueryScope.js"

export function useAssignments(context, params = {}) {
  const { tenantId, ready, assignmentsKey } = taskQueryScope(context)
  return useQuery({
    queryKey: [...assignmentsKey, "list", params],
    enabled: ready,
    retry: false,
    queryFn: ({ signal }) => taskApi.getAssignments(tenantId, params, signal),
  })
}

export function useAssignment(context, assignmentId) {
  const { tenantId, ready, assignmentsKey } = taskQueryScope(context)
  return useQuery({
    queryKey: [...assignmentsKey, "detail", assignmentId],
    enabled: ready && Boolean(assignmentId),
    retry: false,
    refetchOnMount: "always",
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: ({ signal }) => taskApi.getAssignment(tenantId, assignmentId, signal),
  })
}

export function useUpdateAssignee(context, assignmentId) {
  const { tenantId, assignmentsKey } = taskQueryScope(context)
  const queryClient = useQueryClient()

  return useMutation({
    retry: false,
    mutationFn: (data) => taskApi.updateAssignee(tenantId, assignmentId, data),
    // AssigneeUpdateResponse is not AssignmentDetailResponse.
    onSuccess: () => queryClient.invalidateQueries({ queryKey: assignmentsKey, refetchType: "none" }),
  })
}
