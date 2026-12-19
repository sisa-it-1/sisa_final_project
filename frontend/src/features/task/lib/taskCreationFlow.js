import { getTaskErrorKey } from "./taskErrors.js"

// Creation has no idempotency key. If the response is lost, don't send it again
// from the same editor. The user must first check the task list.
export function createTaskCreationFlow() {
  let state = { phase: "ready", errorKey: null }
  let active = true
  let epoch = 0
  const listeners = new Set()
  function change(values) {
    state = { ...state, ...values }
    listeners.forEach(listener => listener())
  }
  function current(token) {
    return active && token === epoch
  }
  async function submit(create, onCreated) {
    if (!active || state.phase !== "ready") return false
    const token = ++epoch
    change({ phase: "submitting", errorKey: null })
    let result
    try {
      result = await create()
    } catch (error) {
      if (!current(token)) return false
      const confirmedRejection = [400, 409, 422, 429].includes(error?.status)
      const denied = [401, 403, 404].includes(error?.status)
      change({ phase: confirmedRejection ? "ready" : denied ? "denied" : "uncertain",
        errorKey: getTaskErrorKey(error) })
      return false
    }
    if (!current(token)) return false
    change({ phase: "created" })
    try {
      await onCreated(result)
    } catch {
      // The creation was confirmed even if client navigation failed.
      return false
    }
    return true
  }
  return {
    getSnapshot: () => state,
    subscribe(listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    submit,
    activate() {
      active = true
      if (state.phase === "submitting") change({ phase: "uncertain" })
    },
    deactivate() {
      active = false
      epoch += 1
    },
  }
}
