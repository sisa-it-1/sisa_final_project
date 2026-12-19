import { protectedApi } from "../../../api/protectedApi.js"

function tenantPath(tenantId, resource) {
  if (!/^[1-9]\d{0,18}$/.test(String(tenantId))) {
    throw new TypeError("A valid tenant ID is required.")
  }

  return `/tenants/${tenantId}/${resource}`
}

function resourcePath(tenantId, resource, id) {
  if (!/^[1-9]\d{0,18}$/.test(String(id))) {
    throw new TypeError("A valid resource ID is required.")
  }

  return `${tenantPath(tenantId, resource)}/${id}`
}

export const taskApi = {
  getTasks(tenantId, params = {}, signal) {
    return protectedApi.get(tenantPath(tenantId, "tasks"), { params, signal })
  },
  getTask(tenantId, taskId, signal) {
    return protectedApi.get(resourcePath(tenantId, "tasks", taskId), { signal })
  },
  createTask(tenantId, data, signal) {
    return protectedApi.post(tenantPath(tenantId, "tasks"), data, { signal })
  },
  updateTask(tenantId, taskId, data, signal) {
    return protectedApi.patch(resourcePath(tenantId, "tasks", taskId), data, { signal })
  },
  publishTask(tenantId, taskId, data, signal) {
    return protectedApi.post(`${resourcePath(tenantId, "tasks", taskId)}/publish`, data, { signal })
  },
  cancelTask(tenantId, taskId, data, signal) {
    return protectedApi.post(`${resourcePath(tenantId, "tasks", taskId)}/cancel`, data, { signal })
  },
  getAssignments(tenantId, params = {}, signal) {
    return protectedApi.get(tenantPath(tenantId, "assignments"), { params, signal })
  },
  getAssignment(tenantId, assignmentId, signal) {
    return protectedApi.get(resourcePath(tenantId, "assignments", assignmentId), { signal })
  },
  updateAssignee(tenantId, assignmentId, data, signal) {
    return protectedApi.patch(
      `${resourcePath(tenantId, "assignments", assignmentId)}/assignee`,
      data,
      { signal },
    )
  },
}
