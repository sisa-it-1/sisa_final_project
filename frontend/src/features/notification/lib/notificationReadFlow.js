import { NotificationResponseError } from "./notificationApiContract.js"
import { getNotificationErrorKey, isNotificationAccessRevoked } from "./notificationErrors.js"

// Outcomes of a failed PATCH:
// - denied: access revoked (401/403)
// - rejected: the server (or the client) definitely did not apply the write
// - notFound / conflict: the list is out of date and must be reloaded
// - uncertain: network, timeout, 5xx, cancellation or a malformed 2xx body
export function classifyReadError(error) {
  if (error instanceof NotificationResponseError) return "uncertain"
  if (error?.name === "NotificationRequestError") return "rejected"
  const status = error?.status
  if (status === 401 || status === 403) return "denied"
  if (status === 404) return "notFound"
  if (status === 409) return "conflict"
  if (status === 400 || status === 422 || status === 429) return "rejected"
  // Never dispatched (client validation or early cancellation): nothing can have been written.
  if (status == null && error?.dispatched === false) return "rejected"
  return "uncertain"
}

// QueryObserver.refetch with throwOnError can still resolve with the previous cached data
// (error result, cancelled fetch or an unchanged stale entry). Only a successful fetch that
// completed after `startedAt` counts as a confirmation.
export function verifiedNotificationList(result, startedAt) {
  if (result?.isSuccess !== true || result.isError === true || result.error != null ||
      result.isFetching === true || !result.data || !(result.dataUpdatedAt >= startedAt)) {
    throw result?.error ?? new Error("Fresh notification list was not confirmed.")
  }
  return result.data
}

const IDLE = Object.freeze({
  phase: "idle", // idle | writing | reloading | reloadRequired
  id: null,
  reason: null, // committed | stale | uncertain | notFound | conflict
  errorKey: null,
  denied: false,
  rejection: null, // { id, errorKey }
  notice: null, // "read" | "reloaded"
})

// A small store independent of React. Only one write may be unresolved at a time:
// the affected write stays locked until a fresh list GET is confirmed.
// A route unmount invalidates the epoch so delayed work cannot touch state or issue a GET.
export function createNotificationReadFlow({ now = Date.now } = {}) {
  let state = IDLE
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
  function revokeNow() {
    change({ ...IDLE, denied: true })
  }

  async function reconcile(refetch, token, id, reason) {
    change({ phase: "reloading", id, reason, errorKey: null, notice: null })
    const startedAt = now()
    let data
    try {
      const result = await refetch({ throwOnError: true, cancelRefetch: true })
      if (!current(token)) return false
      data = verifiedNotificationList(result, startedAt)
    } catch (error) {
      if (!current(token)) return false
      if (isNotificationAccessRevoked(error)) {
        revokeNow()
      } else {
        change({ phase: "reloadRequired", id, reason, errorKey: getNotificationErrorKey(error) })
      }
      return false
    }

    const committed = reason === "committed" || reason === "stale"
    const item = data.items.find(candidate => candidate.id === id)
    if (committed && item && item.readAt === null) {
      // The write was acknowledged but fresh data still shows it unread: do not unlock.
      change({ phase: "reloadRequired", id, reason: "stale", errorKey: "notification.errors.stillUnread" })
      return false
    }
    change({ ...IDLE, notice: committed ? "read" : "reloaded" })
    return true
  }

  async function submit(id, write, refetch) {
    if (!active || state.denied || state.phase !== "idle") return false
    const token = ++epoch
    change({ phase: "writing", id, reason: null, errorKey: null, rejection: null, notice: null })
    try {
      await write()
    } catch (error) {
      if (!current(token)) return false
      const kind = classifyReadError(error)
      const errorKey = getNotificationErrorKey(error)
      if (kind === "denied") revokeNow()
      else if (kind === "rejected") change({ ...IDLE, rejection: { id, errorKey } })
      else change({ phase: "reloadRequired", id, reason: kind, errorKey })
      return false
    }
    if (!current(token)) return false
    // The PATCH response is never copied into the list; only a fresh GET reconciles it.
    return reconcile(refetch, token, id, "committed")
  }

  function reload(refetch) {
    if (!active || state.denied || state.phase !== "reloadRequired") return Promise.resolve(false)
    return reconcile(refetch, ++epoch, state.id, state.reason)
  }

  function revoke() {
    if (!state.denied) {
      epoch += 1
      revokeNow()
    }
  }

  function dismiss() {
    if (state.rejection || state.notice) change({ rejection: null, notice: null })
  }

  function activate() {
    active = true
    // React StrictMode may unsubscribe and subscribe again during setup.
    // An interrupted lifecycle demands a fresh GET; the write is never replayed.
    if (state.phase === "writing" || state.phase === "reloading") {
      change({ phase: "reloadRequired", reason: "uncertain", errorKey: null })
    }
  }
  function deactivate() {
    active = false
    epoch += 1
  }

  return { getSnapshot, subscribe, submit, reload, revoke, dismiss, activate, deactivate }
}
