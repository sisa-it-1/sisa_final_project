import { ApiError, normalizeApiError } from "../../../api/errors.js"
import { getApiErrorKey } from "../../../api/errorMessages.js"
import { createProtectedClient } from "../../../api/protectedClient.js"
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

export function createAuthOwner(queryClient, { origin, browser = globalThis, tokens = store, env }) {
  const listeners = new Set()
  let snapshot = { ...anonymous, status: "initializing" }
  let session = null
  let coordinator
  let initialization
  let renewal
  let renewalGeneration
  let signingOut
  let recovering = null
  let tenantSelectionAllowedAt = 0
  let retiredGeneration = -1
  let renewAt
  let timer
  let disposed = false

  function publish(next, { propagate = false } = {}) {
    if (disposed) return
    snapshot = next
    let failure
    for (const listener of listeners) {
      try {
        listener()
      } catch (error) {
        // Keep notifying other subscribers, especially when retiring a session.
        if (propagate) failure ??= normalizeApiError(error)
      }
    }
    // Only explicit actions and session commits have a caller to handle failure.
    // Background notifications must not interrupt inspection or renewal.
    if (failure) throw failure
  }

  function loss(notice, failure) {
    const status = coordinator?.controlStatus
    if (status === "uncertain") {
      const state = unavailable("auth.uncertain")
      if (coordinator.recoverable) state.recoverable = true
      return coordinator.logoutPhase ? { ...state, logoutNotice: "auth.logoutUnconfirmed" } : state
    }
    if (status === "unavailable") return unavailable("auth.unavailable")
    return {
      ...anonymous, notice, expired: notice === "auth.expired",
      detail: failure?.status && failure.status !== 401 ? getApiErrorKey(failure) : null,
      seconds: failure?.retryAfterSeconds,
    }
  }

  function logoutResult(failure) {
    const phase = coordinator.logoutPhase
    const status = coordinator.controlStatus
    if (status === "uncertain") return loss(null)
    if (status === "unavailable") {
      const sent = phase === "dispatched" || phase === "received" || phase === "remote"
      return { ...loss(null), logoutNotice: sent ? "auth.logoutUnconfirmed" : "auth.logoutNotSent" }
    }
    if (phase === "remote") {
      // A shared blocked record never proves that the server accepted logout.
      return {
        ...anonymous, status: status === "pending" ? "loggingOut" : "anonymous",
        logoutNotice: "auth.sessionEndedElsewhere",
      }
    }
    if (!phase && coordinator.logoutReplaced) return loss("auth.changed")
    if (!failure && phase === "received" && status === "blocked") {
      return { ...loss(null), logoutNotice: "auth.loggedOut" }
    }
    const logoutNotice = !phase || phase === "preparing" ? "auth.logoutNotSent" :
      phase === "dispatched" ? "auth.logoutFailed" : "auth.logoutUnconfirmed"
    return { ...loss(null, failure), logoutNotice }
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
    if (!previous || !next || previous.scope !== next.scope || previous.tenantId !== next.tenantId) {
      queryClient.clear()
    }
    if (disposed || next !== session) return
    if (!next) {
      if (signingOut) publish(snapshot, { propagate: true })
      else if (coordinator.logoutPhase === "remote") publish(logoutResult())
      else publish(loss(previous ? "auth.changed" : null))
      return
    }
    renewAt = renewalTime(next.expiresAt, Date.now())
    schedule(Math.min(renewAt, next.expiresAt))
    publish({ ...next, status: "authenticated", expired: false }, { propagate: true })
  }

  async function refresh(initial) {
    const expected = coordinator.generation
    const expiresAt = session?.expiresAt
    try {
      // Wait once for the current mutation to release the lock. New mutations
      // join this renewal before acquiring it. Never poll a busy coordinator.
      if (coordinator.csrfActive) await coordinator.whenSettled()
      await coordinator.request(undefined, expected)
    } catch (error) {
      const failure = normalizeApiError(error)
      if (disposed || session || expected <= retiredGeneration || coordinator.generation > expected + 1) return failure
      if (snapshot.logoutNotice) return failure
      if (failure.kind === "cancelled" && snapshot.notice) return failure
      const expired = (expiresAt != null && expiresAt <= Date.now()) || failure.code === "AUTH_REFRESH_TOKEN_INVALID"
      const notice = expired ? "auth.expired" : initial ? "auth.restoreFailed" : "auth.renewFailed"
      publish(loss(notice, failure))
      return failure
    }
  }

  function renew() {
    if (!renewal) {
      renewalGeneration = coordinator.generation
      renewal = refresh(false).finally(() => { renewal = null })
      publish(tokens.hasAccessToken(session.expiresAt)
        ? { ...snapshot, status: "refreshing" }
        : { ...anonymous, status: "refreshing", expired: true })
    }
    return renewal
  }

  function checkSession() {
    if (disposed || !coordinator || signingOut) return
    coordinator.reconcile()
    coordinator.google.check()
    if (!session || coordinator.contextActive) return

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

    if (due && session) renew()
  }

  // Each client closes over one owner. A rotation preserves the generation,
  // while invalidation and explicit login retire every prior operation.
  function current({ signal, generation }, failure) {
    if (disposed || signal?.aborted) throw new ApiError("cancelled")
    coordinator?.reconcile()
    if (generation !== undefined && generation !== coordinator?.generation) {
      // The failed rotation itself can have synchronously cleared this session.
      if (failure && !session && coordinator.generation === generation + 1) throw failure
      throw new ApiError("cancelled")
    }
    if (failure) throw failure
    if (!session || coordinator.blocked) throw new ApiError("authentication")
    if (tokens.hasAccessToken(session.expiresAt)) return tokens.getAccessToken()
    if (session.expiresAt > Date.now()) {
      coordinator.invalidate(coordinator.generation)
      throw new ApiError("authentication")
    }
    return null
  }

  const { api: protectedApi, sendMutation } = createProtectedClient({
    capture(signal) {
      current({ signal })
      return coordinator.generation
    },
    current,
    prepare(operation, rejectedToken) {
      const token = current(operation)
      if (renewal && renewalGeneration === operation.generation) return renewal
      if (coordinator.controlStatus === "pending") throw new ApiError("busy")
      if (!token || token.accessToken === rejectedToken) {
        if (coordinator.contextActive) throw new ApiError("busy")
        return renew()
      }
    },
    mutate: operation => coordinator.mutate(operation),
  })

  function pageHide(event) {
    if (!event.persisted) dispose()
    else coordinator.google.actions.cancel()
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
      coordinator = createCoordinatedAuth({
        getUser: () => session?.user ?? null, onChange, sendMutation, requireGuest, executeLogin,
      }, { origin, browser, tokens, env })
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
    if (status === "pending" && coordinator.logoutPhase === "remote") {
      queryClient.clear()
      publish(logoutResult())
      coordinator.reconcile()
      await coordinator.whenSettled()
    } else if (!coordinator.blocked && (status === "ready" || status === "pending")) {
      await refresh(true)
    } else {
      queryClient.clear()
      publish(loss(status === "blocked" && !coordinator.logoutPhase ? "auth.restoreFailed" : null))
    }
  }

  function initialize(predecessor) {
    initialization ??= Promise.resolve(predecessor).then(start)
    return initialization
  }

  function requireGuest(signal) {
    if (disposed || signal?.aborted) throw new ApiError("cancelled")
    if (!coordinator || snapshot.status === "unavailable") throw new ApiError("authentication")
    if (signingOut || snapshot.status !== "anonymous" || coordinator.active || coordinator.csrfActive) {
      throw new ApiError("busy")
    }
  }

  // A rendered guest action can outlive both the render and its session state.
  function canStartGuestAction() {
    if (disposed || !coordinator) return false
    try {
      coordinator.reconcile()
      requireGuest()
      return !["pending", "uncertain", "unavailable"].includes(coordinator.controlStatus)
    } catch {
      return false
    }
  }

  async function executeLogin(begin, signal) {
    requireGuest(signal)
    const pending = { ...anonymous, status: "authenticating" }
    const controller = new AbortController()
    const login = begin(signal ? AbortSignal.any([signal, controller.signal]) : controller.signal)
    try {
      publish(pending, { propagate: true })
      await login
    } catch (error) {
      // Publication can throw before the queued login starts. Retire only this flight.
      controller.abort()
      await Promise.allSettled([login])
      const failure = normalizeApiError(error)
      if (!disposed && snapshot === pending) publish(loss(null))
      throw failure
    }
  }

  // Component lifetime cannot cancel logout. All callers share the same outcome.
  function signOut() {
    if (signingOut) return signingOut
    if (disposed) return Promise.reject(new ApiError("cancelled"))
    if (!session && !(coordinator?.active && ["initializing", "authenticating"].includes(snapshot.status))) {
      return Promise.reject(new ApiError("authentication"))
    }

    const result = Promise.withResolvers()
    function finish(failure) {
      try {
        if (!disposed) {
          coordinator.reconcile()
          publish(logoutResult(failure), { propagate: true })
        }
      } catch (error) {
        throw failure ?? normalizeApiError(error)
      } finally {
        signingOut = null
      }
      if (failure) throw failure
    }
    signingOut = result.promise.then(() => finish(), error => finish(normalizeApiError(error)))
    retiredGeneration = coordinator.generation
    clearTimeout(timer)
    snapshot = { ...anonymous, status: "loggingOut" }
    result.resolve(coordinator.logout())
    return signingOut
  }

  // Explicit recovery from a recoverable uncertainty. Duplicate requests share one
  // attempt. The result is derived from the durable record, never assumed.
  function recoverSession() {
    if (recovering) return recovering
    if (disposed) return Promise.reject(new ApiError("cancelled"))
    if (!coordinator || snapshot.status !== "unavailable" || !snapshot.recoverable || signingOut) {
      return Promise.reject(new ApiError("authentication"))
    }
    let attempt
    try {
      attempt = coordinator.recover()
    } catch (error) {
      return Promise.reject(normalizeApiError(error))
    }
    publish({ ...unavailable("auth.uncertain"), recoverable: true, recovering: true })
    recovering = attempt.then(() => {
      if (!disposed) publish({ ...anonymous, logoutNotice: "auth.recovered" })
    }, error => {
      const failure = normalizeApiError(error)
      if (!disposed) {
        coordinator.reconcile()
        const state = loss(null)
        publish(state.status === "unavailable" && failure.kind !== "cancelled"
          ? { ...state, recoveryError: getApiErrorKey(failure), seconds: failure.retryAfterSeconds }
          : state)
      }
      throw failure
    }).finally(() => { recovering = null })
    return recovering
  }

  async function selectTenant(tenantId) {
    if (signingOut || renewal || coordinator?.contextActive) throw new ApiError("busy")
    const remaining = Math.ceil((tenantSelectionAllowedAt - Date.now()) / 1000)
    if (remaining > 0) throw new ApiError("rateLimit", { status: 429, retryAfterSeconds: remaining })
    const token = current({})
    if (!token) {
      checkSession()
      throw new ApiError("busy")
    }
    try {
      await coordinator.selectTenant(tenantId, token)
    } catch (error) {
      if (error.retryAfterSeconds) {
        tenantSelectionAllowedAt = Date.now() + error.retryAfterSeconds * 1000
      }
      if (!session && !signingOut && !disposed) publish(loss("auth.changed", error))
      throw error
    } finally {
      checkSession()
    }
  }

  function guestOperation(name) {
    return async (data, signal) => {
      requireGuest(signal)
      const pending = coordinator[name](data, signal)
      coordinator.google.actions.cancel()
      return pending
    }
  }

  async function whenSettled() {
    await initialization
    await renewal
    await coordinator?.whenSettled()
    if (signingOut) await Promise.allSettled([signingOut])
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
    initialize, dispose, whenSettled, checkSession, protectedApi,
    getSnapshot: () => snapshot,
    subscribe(listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    actions: {
      canStartGuestAction,
      get google() { return coordinator?.google.actions ?? null },
      signIn: (credentials, signal) => executeLogin(waiting => coordinator.login(credentials, waiting), signal),
      signOut,
      recoverSession,
      selectTenant,
      signup: guestOperation("signup"),
      verifyEmail: guestOperation("verifyEmail"),
      resendVerificationCode: guestOperation("resendVerificationCode"),
    },
  }
}
