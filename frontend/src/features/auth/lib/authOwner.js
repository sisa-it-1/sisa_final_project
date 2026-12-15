import { ApiError, normalizeApiError } from "../../../api/errors.js"
import { getApiErrorKey } from "../../../api/errorMessages.js"
import * as store from "./accessToken.js"
import { createCoordinatedAuth } from "./refreshCoordinator.js"

const anonymous = { status: "anonymous", user: null, expired: false }

function unavailable(notice) {
  return { ...anonymous, status: "unavailable", notice }
}

function validOrigin(origin, browser) {
  try {
    return origin === new URL(origin).origin && origin !== "null" && browser.location.origin === origin
  } catch {
    return false
  }
}

// Use the verified remaining lifetime, including time already spent confirming Me.
function renewalTime(expiresAt, now) {
  const lead = Math.min(30000, Math.floor((expiresAt - now) / 2))
  return Math.max(now + 5000, expiresAt - lead)
}

export function createAuthOwner(queryClient, { origin, browser = globalThis, tokens = store }) {
  const listeners = new Set()
  let snapshot = { ...anonymous, status: "initializing" }
  let session = null
  let coordinator
  let initialization
  let renewal
  let renewAt
  let timer
  let disposed = false

  function publish(next) {
    if (disposed) return
    snapshot = next
    for (const listener of listeners) listener()
  }

  function loss(notice, failure) {
    const status = coordinator?.controlStatus
    if (status === "uncertain") return unavailable("auth.uncertain")
    if (status === "unavailable") return unavailable("auth.unavailable")
    return {
      ...anonymous, notice, expired: notice === "auth.expired",
      detail: failure?.status && failure.status !== 401 ? getApiErrorKey(failure) : null,
      seconds: failure?.retryAfterSeconds,
    }
  }

  function schedule(at) {
    clearTimeout(timer)
    const captured = session
    const generation = coordinator.generation
    timer = setTimeout(() => {
      if (!disposed && session === captured && generation === coordinator.generation) checkSession()
    }, Math.min(2147483647, Math.max(0, at - Date.now())))
  }

  function onChange(next) {
    if (disposed || !coordinator) return
    clearTimeout(timer)
    const previous = session
    session = next
    // QueryClient.clear synchronously destroys (and cancels) all current queries.
    // There are no public queries yet. Never defer removal to a later session.
    if (!previous || !next) queryClient.clear()
    if (!next) {
      publish(loss(previous ? "auth.changed" : null))
      return
    }
    renewAt = renewalTime(next.expiresAt, Date.now())
    schedule(Math.min(renewAt, next.expiresAt))
    publish({ ...next, status: "authenticated", expired: false })
  }

  async function refresh(initial) {
    const expected = coordinator.generation
    const expiresAt = session?.expiresAt
    try {
      await coordinator.request(undefined, expected)
    } catch (error) {
      if (disposed || session || coordinator.generation > expected + 1) return
      const failure = normalizeApiError(error)
      if (failure.kind === "cancelled" && snapshot.notice) return
      const expired = (expiresAt != null && expiresAt <= Date.now()) || failure.code === "AUTH_REFRESH_TOKEN_INVALID"
      const notice = expired ? "auth.expired" : initial ? "auth.restoreFailed" : "auth.renewFailed"
      publish(loss(notice, failure))
    }
  }

  function checkSession() {
    if (disposed || !coordinator) return
    coordinator.reconcile()
    if (!session) return

    const now = Date.now()
    const valid = tokens.hasAccessToken(session.expiresAt)
    if (!valid && session.expiresAt > now) {
      coordinator.invalidate(coordinator.generation)
      return
    }

    const visible = !browser.document.hidden
    const due = now >= renewAt && visible
    if (!valid && snapshot.user) publish({ ...anonymous, status: "refreshing", expired: true })
    if (valid) schedule(!renewal && visible && !due ? renewAt : session.expiresAt)
    else if (visible && !due && !renewal) schedule(renewAt)

    if (!due || renewal) return
    renewal = refresh(false).finally(() => { renewal = null })
    if (valid) publish({ ...snapshot, status: "refreshing" })
  }

  function pageHide(event) {
    if (!event.persisted) dispose()
  }

  async function start() {
    if (disposed) return
    if (!validOrigin(origin, browser)) {
      queryClient.clear()
      publish(unavailable(origin === null ? "auth.disabled" : "auth.origin"))
      return
    }
    try {
      if (typeof AbortSignal.any !== "function") throw new ApiError("authentication")
      coordinator = createCoordinatedAuth({ getUser: () => session?.user ?? null, onChange },
        { origin, browser, tokens })
    } catch {
      queryClient.clear()
      publish(unavailable("auth.unavailable"))
      return
    }
    browser.addEventListener("focus", checkSession)
    browser.addEventListener("pageshow", checkSession)
    browser.addEventListener("pagehide", pageHide)
    browser.document.addEventListener("visibilitychange", checkSession)

    const status = coordinator.controlStatus
    if (!coordinator.blocked && (status === "ready" || status === "pending")) {
      await refresh(true)
    } else {
      queryClient.clear()
      publish(loss(status === "blocked" ? "auth.restoreFailed" : null))
    }
  }

  function initialize(predecessor) {
    initialization ??= Promise.resolve(predecessor).then(start)
    return initialization
  }

  function requireGuest(signal) {
    if (disposed || signal?.aborted) throw new ApiError("cancelled")
    if (!coordinator || snapshot.status === "unavailable") throw new ApiError("authentication")
    if (snapshot.status !== "anonymous" || coordinator.active) throw new ApiError("busy")
  }

  async function signIn(credentials, signal) {
    requireGuest(signal)
    publish({ ...anonymous, status: "authenticating" })
    try {
      await coordinator.login(credentials, signal)
    } catch (error) {
      if (!disposed && snapshot.status === "authenticating") publish(loss(null))
      throw normalizeApiError(error)
    }
  }

  function guestOperation(name) {
    return async (data, signal) => {
      requireGuest(signal)
      return coordinator[name](data, signal)
    }
  }

  async function whenSettled() {
    await initialization
    await renewal
    await coordinator?.whenSettled()
  }

  function dispose() {
    if (!disposed) {
      disposed = true
      clearTimeout(timer)
      listeners.clear()
      if (coordinator) {
        browser.removeEventListener("focus", checkSession)
        browser.removeEventListener("pageshow", checkSession)
        browser.removeEventListener("pagehide", pageHide)
        browser.document.removeEventListener("visibilitychange", checkSession)
        coordinator.dispose()
        queryClient.clear()
      }
      session = null
      snapshot = anonymous
    }
    return whenSettled()
  }

  return {
    initialize, dispose, whenSettled, checkSession,
    getSnapshot: () => snapshot,
    subscribe(listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    actions: {
      signIn,
      signup: guestOperation("signup"),
      verifyEmail: guestOperation("verifyEmail"),
      resendVerificationCode: guestOperation("resendVerificationCode"),
    },
  }
}
