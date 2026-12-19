import { getTaskErrorKey } from "./taskErrors.js"

// Detail mutations are deliberately single-flight. A 409 or an uncertain
// outcome requires a successful GET before another write is allowed.
export function classifyTaskWriteError(error) {
  const status = error?.status
  if (status === 409) return "conflict"
  if (status === 401 || status === 403 || status === 404) return "denied"
  if (status === 400 || status === 422 || status === 429) return "rejected"
  return "uncertain"
}

export function isTaskAccessDenied(error) {
  return [401, 403, 404].includes(error?.status)
}

// QueryObserver.refetch may resolve with stale cached data on error.
// A failed or cancelled GET must never unlock an editor.
function verifiedDetail(result, previous) {
  if (result?.isSuccess !== true || result.isError === true || result.error != null ||
      result.isFetching === true || !result.data || result.data.id !== previous.id ||
      BigInt(result.data.version) < BigInt(previous.version)) {
    throw result?.error ?? new Error("Fresh task detail was not confirmed.")
  }
  return result.data
}

// This small store owns the write/reload lifecycle independently of React.
// A route unmount invalidates the epoch so delayed work cannot issue another GET.
export function createTaskWriteFlow(initialDetail) {
  let state = { phase: "ready", reason: null, detail: initialDetail, revision: 0, reloadFailed: false, hidden: false, errorKey: null }
  let active = true
  let epoch = 0
  const listeners = new Set()
  const getSnapshot = () => state
  function subscribe(listener) {
    listeners.add(listener)
    return () => listeners.delete(listener)
  }
  function change(values) {
    state = { ...state, ...values }
    listeners.forEach(listener => listener())
  }
  function current(token) {
    return active && token === epoch
  }

  async function fetchLatest(refetch, token, reason) {
    if (!current(token)) return false
    change({ phase: "reloading", reason, reloadFailed: false })
    try {
      const result = await refetch({ throwOnError: true, cancelRefetch: true })
      if (!current(token)) return false
      const detail = verifiedDetail(result, state.detail)
      change({ phase: "ready", reason: reason === "committed" ? "saved" : "reloaded",
        detail, revision: state.revision + 1, reloadFailed: false, hidden: false, errorKey: null })
      return true
    } catch (error) {
      if (!current(token)) return false
      change({ phase: "reloadRequired", reason, reloadFailed: true,
        hidden: state.hidden || isTaskAccessDenied(error), errorKey: getTaskErrorKey(error) })
      return false
    }
  }

  async function submit(write, refetch) {
    if (!active || state.phase !== "ready" || state.hidden) return false
    const token = ++epoch
    change({ phase: "writing", reason: null, reloadFailed: false, errorKey: null })
    try {
      await write()
    } catch (error) {
      if (!current(token)) return false
      const reason = classifyTaskWriteError(error)
      change({ phase: reason === "rejected" ? "ready" : "reloadRequired",
        reason, hidden: reason === "denied", errorKey: getTaskErrorKey(error) })
      return false
    }
    if (!current(token)) return false
    // The mutation response may be partial. Replace the editor only with GET data.
    return fetchLatest(refetch, token, "committed")
  }

  function reload(refetch) {
    if (!active || !["ready", "reloadRequired"].includes(state.phase)) return Promise.resolve(false)
    const reason = state.phase === "reloadRequired" ? state.reason : "manual"
    return fetchLatest(refetch, ++epoch, reason)
  }

  function activate() {
    active = true
    // React StrictMode may unsubscribe and subscribe again during setup.
    // If the lifecycle was interrupted, demand a fresh GET rather than replaying a write.
    if (state.phase === "writing" || state.phase === "reloading") {
      change({ phase: "reloadRequired", reason: "uncertain", reloadFailed: false })
    }
  }
  function deactivate() {
    active = false
    epoch += 1
  }

  return { getSnapshot, subscribe, submit, reload, activate, deactivate }
}
